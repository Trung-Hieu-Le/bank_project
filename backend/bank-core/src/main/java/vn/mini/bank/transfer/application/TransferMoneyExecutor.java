package vn.mini.bank.transfer.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.account.AccountBalances.LockedAccount;
import vn.mini.bank.account.InsufficientBalanceException;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.ledger.LedgerPosting;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.Entry;
import vn.mini.bank.transfer.TransferCompleted;
import vn.mini.bank.transfer.domain.DailyUsageRepository;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransactionGuards;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;
import vn.mini.bank.transfer.domain.TransferLimits;
import vn.mini.bank.transfer.domain.TransferRepository;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * T-Money (đường tạo, dưới ngưỡng OTP): MỘT transaction giữ toàn bộ khóa. Thứ tự khóa bắt buộc
 * (ADR-0002, DD §6.1): {@code idempotency_record} (fence) → {@code daily_usage} → {@code account}
 * (một câu {@code ORDER BY id}). Không gọi Redis/mạng ở trong. Lỗi nghiệp vụ ném {@link
 * TransferException} để rollback; người gọi ghi lệnh {@code FAILED} ở transaction riêng.
 *
 * <p>VÙNG NHẠY CẢM (tiền, khóa, transaction): đổi thứ tự câu lệnh là đổi thiết kế.
 */
@Service
class TransferMoneyExecutor {

    private final TransactionGuards guards;
    private final IdempotencyStore idempotency;
    private final DailyUsageRepository dailyUsage;
    private final AccountBalances balances;
    private final LedgerPosting ledger;
    private final TransferRepository transfers;
    private final AuditWriter audit;
    private final ApplicationEventPublisher events;
    private final TransferLimits limits;
    private final TransferSettings settings;
    private final Clock clock;
    private final TransferGuard guard;
    private final OtpStore otpStore;
    private final OtpService otpService;
    private final OtpSettings otpSettings;

    TransferMoneyExecutor(
            TransactionGuards guards,
            IdempotencyStore idempotency,
            DailyUsageRepository dailyUsage,
            AccountBalances balances,
            LedgerPosting ledger,
            TransferRepository transfers,
            AuditWriter audit,
            ApplicationEventPublisher events,
            TransferLimits limits,
            TransferSettings settings,
            Clock clock,
            TransferGuard guard,
            OtpStore otpStore,
            OtpService otpService,
            OtpSettings otpSettings) {
        this.guard = guard;
        this.otpStore = otpStore;
        this.otpService = otpService;
        this.otpSettings = otpSettings;
        this.guards = guards;
        this.idempotency = idempotency;
        this.dailyUsage = dailyUsage;
        this.balances = balances;
        this.ledger = ledger;
        this.transfers = transfers;
        this.audit = audit;
        this.events = events;
        this.limits = limits;
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional
    Transfer execute(CreateTransfer c) {
        guards.applyTimeouts();
        // (1) Fence D9: câu ghi đầu tiên. Mất quyền → hủy, không ghi gì.
        if (!idempotency.attachTransfer(
                c.initiatorUserId(), c.idempotencyKey(), c.attemptId(), c.transferId())) {
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
        // (2) daily_usage rồi (3) account theo ORDER BY id (một câu)
        LocalDate today = LocalDate.now(clock.withZone(settings.zone()));
        BigDecimal used = dailyUsage.lockAndGet(c.initiatorUserId(), today);
        UUID second =
                c.destinationAccountId() != null ? c.destinationAccountId() : c.sourceAccountId();
        List<LockedAccount> locked = balances.lockForUpdate(c.sourceAccountId(), second);
        LockedAccount src = pick(locked, c.sourceAccountId());
        LockedAccount dst = c.destinationAccountId() == null ? null : pick(locked, second);
        if (src == null || !c.initiatorUserId().equals(src.ownerId())) {
            throw new TransferException(TransferErrorCode.ACCOUNT_NOT_FOUND);
        }

        BigDecimal amount = c.amount().amount();
        checkRules(src, dst, amount, used, c.amount().currency().getCurrencyCode());

        // (4) ghi: lệnh → bút toán → số dư → hạn mức ngày → audit → sự kiện
        Instant now = clock.instant();
        Transfer t =
                new Transfer(
                        c.transferId(),
                        c.initiatorUserId(),
                        src.id(),
                        dst.id(),
                        c.destinationNumber(),
                        c.amount(),
                        c.note(),
                        TransferStatus.COMPLETED,
                        null,
                        null,
                        now,
                        now);
        transfers.insert(t);
        ledger.post(
                t.id(),
                List.of(
                        new Entry(src.id(), Direction.DEBIT, c.amount()),
                        new Entry(dst.id(), Direction.CREDIT, c.amount())));
        try {
            balances.debit(src.id(), c.amount());
        } catch (InsufficientBalanceException e) {
            throw new TransferException(TransferErrorCode.INSUFFICIENT_FUNDS);
        }
        balances.credit(dst.id(), c.amount());
        dailyUsage.add(c.initiatorUserId(), today, amount);
        audit.record(
                new AuditWriter.Event(
                        "TRANSFER_COMPLETED",
                        "SUCCESS",
                        c.initiatorUserId(),
                        t.id(),
                        c.clientIp(),
                        null));
        events.publishEvent(
                TransferCompleted.of(
                        t.id(),
                        src.id(),
                        dst.id(),
                        c.amount(),
                        t.completedAt(),
                        // src/dst đọc dưới FOR UPDATE nên số dư sau lệnh là chính xác
                        src.balance().minus(c.amount()),
                        dst.balance().plus(c.amount()),
                        t.note()));
        return t;
    }

    /** Điều kiện ở {@link TransferRules}, tính trên các dòng đã khóa. */
    private void checkRules(
            LockedAccount src, LockedAccount dst, BigDecimal amount, BigDecimal used, String cur) {
        TransferRules.check(
                limits, party(src), src.balance().amount(), party(dst), amount, used, cur);
    }

    private static TransferRules.Party party(LockedAccount a) {
        return a == null
                ? null
                : new TransferRules.Party(a.id(), a.system(), a.active(), a.currency());
    }

    /**
     * T-Money (xác nhận OTP), DD §6.1: khóa {@code transfer} → bộ đếm OTP → so OTP → {@code
     * daily_usage} → {@code account}. OTP sai ném {@link OtpRejectedException} (rollback, bộ đếm
     * Redis vẫn tăng). Lỗi nghiệp vụ hoặc OTP hết hạn ghi {@code FAILED} ngay trong transaction này
     * rồi commit (chưa có bút toán). Lỗi tạm → rollback.
     *
     * <p>VÙNG NHẠY CẢM (tiền, OTP, khóa).
     */
    @Transactional
    Transfer confirm(UUID userId, UUID ref, String otp, UUID dstId, String clientIp) {
        guards.applyTimeouts();
        Transfer t =
                transfers
                        .findByIdForUpdate(ref)
                        .orElseThrow(
                                () -> new TransferException(TransferErrorCode.TRANSFER_NOT_FOUND));
        if (!userId.equals(t.initiatorUserId())) {
            throw new TransferException(TransferErrorCode.TRANSFER_NOT_FOUND);
        }
        if (t.status() != TransferStatus.PENDING_OTP) {
            return t;
        }
        int attempt = guard.acquireOtpAttempt(userId);
        Instant now = clock.instant();
        var stored = otpStore.get(ref);
        if (stored.isEmpty() || !t.otpExpiresAt().isAfter(now)) {
            return fail(t, TransferErrorCode.OTP_EXPIRED, clientIp);
        }
        if (!otpService.matches(ref, otp, stored.get())) {
            throw new OtpRejectedException(attempt >= otpSettings.maxFails());
        }
        // OTP đúng: reset bộ đếm NGAY (kể cả khi đây là lần thứ 5, Lua đã đặt TTL khóa). Redis lỗi
        // →
        // ném 503, rollback: không để người vừa chuyển tiền xong vẫn bị khóa (review m2).
        guard.clearOtpFailures(userId);
        BigDecimal amount = t.amount().amount();
        LocalDate today = LocalDate.now(clock.withZone(settings.zone()));
        LockedAccount src;
        LockedAccount dst;
        try {
            BigDecimal used = dailyUsage.lockAndGet(userId, today);
            UUID second = dstId != null ? dstId : t.sourceAccountId();
            List<LockedAccount> locked = balances.lockForUpdate(t.sourceAccountId(), second);
            src = pick(locked, t.sourceAccountId());
            dst = dstId == null ? null : pick(locked, second);
            if (src == null || !userId.equals(src.ownerId())) {
                throw new TransferException(TransferErrorCode.ACCOUNT_NOT_FOUND);
            }
            checkRules(src, dst, amount, used, t.amount().currency().getCurrencyCode());
        } catch (TransferException e) {
            if (!e.code().failsOrder()) {
                throw e;
            }
            return fail(t, e.code(), clientIp);
        }
        if (!transfers.markCompleted(ref, dst.id(), now)) {
            throw new IllegalStateException("transfer no longer pending");
        }
        ledger.post(
                ref,
                List.of(
                        new Entry(src.id(), Direction.DEBIT, t.amount()),
                        new Entry(dst.id(), Direction.CREDIT, t.amount())));
        try {
            balances.debit(src.id(), t.amount());
        } catch (InsufficientBalanceException e) {
            // Đã kiểm dưới khóa nên không thể xảy ra; nếu xảy ra thì rollback toàn bộ.
            throw new IllegalStateException("balance changed under lock", e);
        }
        balances.credit(dst.id(), t.amount());
        dailyUsage.add(userId, today, amount);
        audit.record(
                new AuditWriter.Event(
                        "TRANSFER_COMPLETED", "SUCCESS", userId, ref, clientIp, null));
        events.publishEvent(
                TransferCompleted.of(
                        ref,
                        src.id(),
                        dst.id(),
                        t.amount(),
                        now,
                        src.balance().minus(t.amount()),
                        dst.balance().plus(t.amount()),
                        t.note()));
        return t.completed(dst.id(), now);
    }

    private Transfer fail(Transfer t, TransferErrorCode code, String clientIp) {
        if (!transfers.markFailed(t.id(), code.name())) {
            throw new IllegalStateException("transfer no longer pending");
        }
        boolean limit =
                code == TransferErrorCode.PER_TRANSFER_LIMIT_EXCEEDED
                        || code == TransferErrorCode.DAILY_LIMIT_EXCEEDED;
        audit.record(
                new AuditWriter.Event(
                        limit ? "TRANSFER_LIMIT_EXCEEDED" : "TRANSFER_FAILED",
                        limit ? "DENIED" : "FAILURE",
                        t.initiatorUserId(),
                        t.id(),
                        clientIp,
                        code.name()));
        return t.failed(code.name());
    }

    private static LockedAccount pick(List<LockedAccount> locked, UUID id) {
        return locked.stream().filter(a -> a.id().equals(id)).findFirst().orElse(null);
    }
}
