package vn.mini.bank.transfer.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.account.AccountQueries.AccountSummary;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.common.idempotency.IdempotencyStore.Record;
import vn.mini.bank.common.idempotency.IdempotencyStore.State;
import vn.mini.bank.transfer.domain.DailyUsageRepository;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.RequestHash;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;
import vn.mini.bank.transfer.domain.TransferLimits;
import vn.mini.bank.transfer.domain.TransferRepository;

/**
 * Điều phối tạo lệnh (DD §3.2, §6.1). Lớp này KHÔNG {@code @Transactional}: từng bước là bean riêng
 * nên {@code REQUIRES_NEW} có hiệu lực qua proxy và mọi transaction giữ khóa đã kết thúc trước khi
 * bước sau chạy (F11).
 *
 * <p>Dưới ngưỡng OTP: ghi sổ ngay. Từ ngưỡng OTP (và không quá hạn mức lệnh): kiểm sơ bộ không
 * khóa, đạt thì sinh OTP, ghi Redis trước rồi mới ghi {@code transfer} ở {@code PENDING_OTP} (D4).
 * Khóa/rate limit (bước 5) chèn giữa tra key và đặt chỗ.
 */
@Service
public class TransferService {

    private static final Logger log = LoggerFactory.getLogger(TransferService.class);

    private final IdempotencyStore idempotency;
    private final AccountQueries accounts;
    private final TransferMoneyExecutor executor;
    private final TransferFailureRecorder failures;
    private final TransferRepository transfers;
    private final AuditWriter audit;
    private final TransferLimits limits;
    private final TransferSettings settings;
    private final Clock clock;
    private final TransferGuard guard;
    private final OtpStore otpStore;
    private final OtpService otpService;
    private final OtpSettings otpSettings;
    private final PendingTransferRecorder pending;
    private final DailyUsageRepository dailyUsage;

    TransferService(
            IdempotencyStore idempotency,
            AccountQueries accounts,
            TransferMoneyExecutor executor,
            TransferFailureRecorder failures,
            TransferRepository transfers,
            AuditWriter audit,
            TransferLimits limits,
            TransferSettings settings,
            Clock clock,
            TransferGuard guard,
            OtpStore otpStore,
            OtpService otpService,
            OtpSettings otpSettings,
            PendingTransferRecorder pending,
            DailyUsageRepository dailyUsage) {
        this.dailyUsage = dailyUsage;
        this.guard = guard;
        this.otpStore = otpStore;
        this.otpService = otpService;
        this.otpSettings = otpSettings;
        this.pending = pending;
        this.idempotency = idempotency;
        this.accounts = accounts;
        this.executor = executor;
        this.failures = failures;
        this.transfers = transfers;
        this.audit = audit;
        this.limits = limits;
        this.settings = settings;
        this.clock = clock;
    }

    public TransferResult create(CreateTransferCommand c) {
        String hash =
                RequestHash.of(
                        c.sourceAccountId(),
                        c.destinationNumber(),
                        c.amount().toApiString(),
                        c.note());
        // Bước 4: tra key (chỉ đọc)
        Optional<Record> existing = idempotency.find(c.principalId(), c.idempotencyKey());
        if (existing.isPresent() && !expiredDone(existing.get())) {
            return replay(existing.get(), hash, c);
        }
        // Bước 5: khóa chuyển tiền rồi rate limit (chưa có bản ghi nên không tiêu thụ key)
        guard.checkNotLocked(c.principalId());
        try {
            guard.acquireRateSlot(c.principalId());
        } catch (TransferException e) {
            if (e.code() == TransferErrorCode.RATE_LIMITED) {
                audit.recordIndependent(
                        new AuditWriter.Event(
                                "TRANSFER_RATE_LIMITED",
                                "DENIED",
                                c.principalId(),
                                null,
                                c.clientIp(),
                                null));
            }
            throw e;
        }
        // Bước 6: đặt chỗ; thua cuộc đua → quay lại bước 4
        UUID attempt = UUID.randomUUID();
        if (!idempotency.reserve(
                c.principalId(), c.idempotencyKey(), hash, attempt, settings.idempotencyTtl())) {
            Record r =
                    idempotency
                            .find(c.principalId(), c.idempotencyKey())
                            .orElseThrow(() ->
                                    new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE));
            return replay(r, hash, c);
        }
        return run(c, attempt);
    }

    private TransferResult run(CreateTransferCommand c, UUID attempt) {
        try {
            AccountSummary src =
                    accounts.findOwned(c.sourceAccountId(), c.principalId())
                            .filter(a -> !a.system())
                            .orElse(null);
            if (src == null) {
                auditIfNotOwned(c);
                throw new TransferException(TransferErrorCode.ACCOUNT_NOT_FOUND);
            }
            AccountSummary dst = accounts.findByNumber(c.destinationNumber()).orElse(null);
            UUID dstId = dst == null ? null : dst.id();
            CreateTransfer cmd =
                    new CreateTransfer(
                            UUID.randomUUID(),
                            c.principalId(),
                            c.sourceAccountId(),
                            dstId,
                            c.destinationNumber(),
                            c.amount(),
                            c.note(),
                            attempt,
                            c.idempotencyKey(),
                            c.clientIp());
            // Vượt hạn mức mỗi lệnh thì để executor làm FAILED (kiểm hạn mức đi trước nhánh OTP).
            BigDecimal amount = c.amount().amount();
            if (amount.compareTo(BigDecimal.valueOf(limits.otpThreshold())) >= 0
                    && amount.compareTo(BigDecimal.valueOf(limits.maxPerTransfer())) <= 0) {
                TransferErrorCode rejected = precheck(c, src, dst);
                if (rejected == null) {
                    return issueOtp(c, cmd, attempt);
                }
                Transfer failed = failures.record(cmd, rejected);
                complete(c, attempt, failed);
                return TransferResult.of(failed, false);
            }
            Transfer t;
            try {
                t = executor.execute(cmd);
            } catch (TransferException e) {
                if (!e.code().failsOrder()) {
                    throw e;
                }
                t = failures.record(cmd, e.code());
            }
            complete(c, attempt, t);
            return TransferResult.of(t, false);
        } catch (TransferException e) {
            releaseQuietly(c, attempt);
            throw e;
        } catch (RuntimeException e) {
            // Lỗi tạm (lock_timeout, DB, commit không rõ kết quả): xóa chỗ đặt NẾU chưa gắn lệnh.
            // Nếu đã gắn lệnh (có thể đã commit) thì điều kiện không khớp, reaper quyết (bất biến).
            log.warn("transfer create failed transiently: {}", e.getClass().getSimpleName());
            releaseQuietly(c, attempt);
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /**
     * Kiểm sơ bộ không khóa trước khi phát OTP (FR-14, DD §6.3). Bước xác nhận vẫn kiểm lại dưới
     * khóa và là bước quyết định.
     *
     * @return mã lỗi nghiệp vụ, hoặc null nếu đạt
     */
    private TransferErrorCode precheck(
            CreateTransferCommand c, AccountSummary src, AccountSummary dst) {
        BigDecimal balance =
                accounts.listOwned(c.principalId()).stream()
                        .filter(a -> a.id().equals(src.id()))
                        .map(a -> a.balance().amount())
                        .findFirst()
                        .orElseThrow(
                                () -> new TransferException(TransferErrorCode.ACCOUNT_NOT_FOUND));
        LocalDate today = LocalDate.now(clock.withZone(settings.zone()));
        try {
            TransferRules.check(
                    limits,
                    party(src),
                    balance,
                    party(dst),
                    c.amount().amount(),
                    dailyUsage.used(c.principalId(), today),
                    c.amount().currency().getCurrencyCode());
        } catch (TransferException e) {
            return e.code();
        }
        return null;
    }

    private static TransferRules.Party party(AccountSummary a) {
        return a == null
                ? null
                : new TransferRules.Party(a.id(), a.system(), a.active(), a.currency());
    }

    /** Nguồn có thật nhưng của người khác: ghi sự kiện bảo mật, câu trả lời vẫn là 404. */
    private void auditIfNotOwned(CreateTransferCommand c) {
        if (accounts.exists(c.sourceAccountId())) {
            audit.recordIndependent(
                    new AuditWriter.Event(
                            "TRANSFER_ACCESS_DENIED",
                            "DENIED",
                            c.principalId(),
                            null,
                            c.clientIp(),
                            "SOURCE_ACCOUNT"));
        }
    }

    /** D4: OTP vào Redis trước; rồi INSERT {@code PENDING_OTP}. Lỗi Redis → 503, chưa có lệnh. */
    private TransferResult issueOtp(CreateTransferCommand c, CreateTransfer cmd, UUID attempt) {
        String code = otpService.generate();
        otpStore.put(cmd.transferId(), otpService.hmac(cmd.transferId(), code), otpSettings.ttl());
        Transfer t = pending.create(cmd, clock.instant().plus(otpSettings.ttl()));
        complete(c, attempt, t);
        return new TransferResult(
                TransferResult.httpStatusOf(t),
                TransferView.from(t),
                false,
                otpSettings.expose() ? code : null);
    }

    private void complete(CreateTransferCommand c, UUID attempt, Transfer t) {
        try {
            idempotency.complete(
                    c.principalId(),
                    c.idempotencyKey(),
                    attempt,
                    TransferResult.httpStatusOf(t),
                    "{\"transferRef\":\"" + t.id() + "\"}");
        } catch (RuntimeException e) {
            // Tiền đã xong: không trả lỗi. Replay dựa vào transfer_ref, reaper sẽ hoàn tất.
            log.warn("idempotency complete failed: {}", e.getClass().getSimpleName());
        }
    }

    private void releaseQuietly(CreateTransferCommand c, UUID attempt) {
        try {
            idempotency.releaseIfUnattached(c.principalId(), c.idempotencyKey(), attempt);
        } catch (RuntimeException e) {
            log.warn("idempotency release failed: {}", e.getClass().getSimpleName());
        }
    }

    private boolean expiredDone(Record r) {
        return r.state() == State.DONE && r.expiresAt().isBefore(clock.instant());
    }

    /** Replay theo trạng thái HIỆN TẠI của lệnh (ADR-0003); khác nội dung → 422. */
    private TransferResult replay(Record r, String hash, CreateTransferCommand c) {
        if (!r.requestHash().equals(hash)) {
            audit.recordIndependent(
                    new AuditWriter.Event(
                            "TRANSFER_IDEMPOTENCY_MISMATCH",
                            "DENIED",
                            c.principalId(),
                            null,
                            c.clientIp(),
                            null));
            throw new TransferException(TransferErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        if (r.transferRef() == null) {
            throw new TransferException(
                    r.state() == State.IN_PROGRESS
                            ? TransferErrorCode.REQUEST_IN_PROGRESS
                            : TransferErrorCode.INTERNAL_ERROR);
        }
        Transfer t =
                transfers
                        .findById(r.transferRef())
                        .orElseThrow(() -> new TransferException(TransferErrorCode.INTERNAL_ERROR));
        return TransferResult.of(t, true);
    }
}
