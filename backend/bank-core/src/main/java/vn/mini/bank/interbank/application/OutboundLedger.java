package vn.mini.bank.interbank.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.account.AccountBalances.LockedAccount;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.interbank.InterbankCommand;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.domain.InterbankTransfer;
import vn.mini.bank.interbank.domain.InterbankTransfer.Status;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankMetrics;
import vn.mini.bank.ledger.LedgerPosting;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.Entry;
import vn.mini.bank.ledger.LedgerPosting.PostingKind;
import vn.mini.bank.transfer.TransferPolicy;
import vn.mini.bank.transfer.TransferPolicy.OtpCheck;

/**
 * Các transaction tiền của lệnh đi (DD §6.1). Thứ tự khóa bắt buộc: dòng lệnh (nếu có) → {@code
 * daily_usage} → {@code account} theo id, rồi mới chèn lệnh. Không gọi mạng ở trong.
 *
 * <p>VÙNG NHẠY CẢM (tiền, khóa, transaction): đổi thứ tự câu lệnh là đổi thiết kế.
 */
@Service
@InterbankEnabled
class OutboundLedger {

    /** Tài khoản bù trừ Napas (V9). */
    static final UUID CLEARING_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");

    private static final Logger log = LoggerFactory.getLogger(OutboundLedger.class);
    private static final long FIRST_REQUERY_SECONDS = 30;

    private final TransferPolicy policy;
    private final AccountBalances balances;
    private final LedgerPosting ledger;
    private final InterbankRepository transfers;
    private final AuditWriter audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final InterbankMetrics metrics;

    OutboundLedger(
            TransferPolicy policy,
            AccountBalances balances,
            LedgerPosting ledger,
            InterbankRepository transfers,
            AuditWriter audit,
            ApplicationEventPublisher events,
            Clock clock,
            InterbankMetrics metrics) {
        this.metrics = metrics;
        this.policy = policy;
        this.balances = balances;
        this.ledger = ledger;
        this.transfers = transfers;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Kiểm quy tắc dưới khóa rồi chèn lệnh ở trạng thái của bước này.
     *
     * @param draft lệnh chưa có trạng thái; {@code otpExpiresAt} khác null nghĩa là cần OTP
     * @return lệnh đã ghi, hoặc null nếu key đã tồn tại (không ghi gì)
     */
    @Transactional
    InterbankTransfer create(InterbankTransfer draft, String clientIp) {
        policy.applyTransactionTimeouts();
        LocalDate today = policy.today();
        BigDecimal used = policy.lockDailyUsage(draft.initiatorUserId(), today);
        InterbankErrorCode rejected = check(draft, used);
        Status status =
                rejected != null
                        ? Status.FAILED
                        : draft.otpExpiresAt() != null ? Status.PENDING_OTP : Status.PENDING;
        InterbankTransfer t =
                with(
                        draft,
                        status,
                        rejected == null ? null : rejected.name(),
                        status == Status.PENDING ? today : null);
        if (!transfers.insertIfAbsent(t, status == Status.PENDING ? firstQuery() : null)) {
            return null;
        }
        switch (status) {
            case PENDING -> book(t, today, clientIp);
            case PENDING_OTP -> record("INTERBANK_OTP_ISSUED", "SUCCESS", t, clientIp, null);
            default -> recordFailure(t, rejected, clientIp);
        }
        metrics.transfer(status.name(), InterbankMetrics.OUTBOUND);
        log.info("interbank order created ref={} status={}", t.id(), status);
        return t;
    }

    /** Xác nhận OTP; OTP sai thì ném lỗi và rollback (bộ đếm Redis vẫn tăng). */
    @Transactional
    InterbankTransfer confirm(UUID userId, UUID ref, String otp, String clientIp) {
        policy.applyTransactionTimeouts();
        InterbankTransfer t =
                transfers
                        .findByIdForUpdate(ref)
                        .filter(x -> x.initiatorUserId().equals(userId))
                        .orElseThrow(() ->
                                new InterbankException(InterbankErrorCode.TRANSFER_NOT_FOUND));
        if (t.status() != Status.PENDING_OTP) {
            return t;
        }
        if (policy.verifyOtp(userId, ref, otp, t.otpExpiresAt()) == OtpCheck.EXPIRED) {
            return fail(t, InterbankErrorCode.OTP_EXPIRED, clientIp);
        }
        LocalDate today = policy.today();
        BigDecimal used = policy.lockDailyUsage(userId, today);
        InterbankErrorCode rejected = check(t, used);
        if (rejected != null) {
            return fail(t, rejected, clientIp);
        }
        if (!transfers.markPending(ref, today, firstQuery())) {
            throw new IllegalStateException("transfer no longer waiting for otp");
        }
        InterbankTransfer pending = with(t, Status.PENDING, null, today);
        book(pending, today, clientIp);
        metrics.transfer(Status.PENDING.name(), InterbankMetrics.OUTBOUND);
        log.info("interbank order confirmed ref={}", ref);
        return pending;
    }

    /** Khóa tài khoản theo id rồi kiểm; trả mã lỗi nghiệp vụ hoặc null. */
    private InterbankErrorCode check(InterbankTransfer t, BigDecimal usedToday) {
        List<LockedAccount> locked = balances.lockForUpdate(t.sourceAccountId(), CLEARING_ID);
        LockedAccount source =
                locked.stream()
                        .filter(a -> a.id().equals(t.sourceAccountId()))
                        .filter(a -> !a.system() && t.initiatorUserId().equals(a.ownerId()))
                        .findFirst()
                        .orElseThrow(
                                () -> new InterbankException(InterbankErrorCode.ACCOUNT_NOT_FOUND));
        BigDecimal amount = t.amount().amount();
        // Lệnh liên ngân hàng chỉ có VND (yêu cầu §6); tài khoản khác tiền tệ coi như không dùng
        // được.
        if (!source.active()
                || !source.currency().equals(t.amount().currency().getCurrencyCode())) {
            return InterbankErrorCode.SOURCE_ACCOUNT_INACTIVE;
        }
        if (policy.exceedsPerTransfer(amount)) {
            return InterbankErrorCode.PER_TRANSFER_LIMIT_EXCEEDED;
        }
        if (source.balance().amount().compareTo(amount) < 0) {
            return InterbankErrorCode.INSUFFICIENT_FUNDS;
        }
        if (policy.exceedsDaily(usedToday, amount)) {
            return InterbankErrorCode.DAILY_LIMIT_EXCEEDED;
        }
        return null;
    }

    /** Bút toán → số dư → hạn mức → audit → outbox, cùng transaction. */
    private void book(InterbankTransfer t, LocalDate today, String clientIp) {
        ledger.postInterbank(
                t.id(),
                PostingKind.ORIGINAL,
                List.of(
                        new Entry(t.sourceAccountId(), Direction.DEBIT, t.amount()),
                        new Entry(CLEARING_ID, Direction.CREDIT, t.amount())));
        balances.debit(t.sourceAccountId(), t.amount());
        balances.credit(CLEARING_ID, t.amount());
        policy.addDailyUsage(t.initiatorUserId(), today, t.amount().amount());
        record("INTERBANK_CREATED", "SUCCESS", t, clientIp, null);
        events.publishEvent(InterbankCommand.send(t.id()));
    }

    private InterbankTransfer fail(InterbankTransfer t, InterbankErrorCode code, String clientIp) {
        if (!transfers.failPendingOtp(t.id(), code.name())) {
            throw new IllegalStateException("transfer no longer waiting for otp");
        }
        recordFailure(t, code, clientIp);
        metrics.transfer(Status.FAILED.name(), InterbankMetrics.OUTBOUND);
        return with(t, Status.FAILED, code.name(), null);
    }

    private void recordFailure(InterbankTransfer t, InterbankErrorCode code, String clientIp) {
        boolean limit =
                code == InterbankErrorCode.PER_TRANSFER_LIMIT_EXCEEDED
                        || code == InterbankErrorCode.DAILY_LIMIT_EXCEEDED;
        record(
                limit ? "INTERBANK_LIMIT_EXCEEDED" : "INTERBANK_FAILED",
                limit ? "DENIED" : "FAILURE",
                t,
                clientIp,
                code.name());
    }

    private void record(
            String type, String result, InterbankTransfer t, String clientIp, String detail) {
        audit.record(
                AuditWriter.Event.interbank(
                        type, result, t.initiatorUserId(), t.id(), clientIp, detail));
    }

    private Instant firstQuery() {
        return clock.instant().plusSeconds(FIRST_REQUERY_SECONDS);
    }

    private static InterbankTransfer with(
            InterbankTransfer t, Status status, String errorCode, LocalDate usageDate) {
        return new InterbankTransfer(
                t.id(),
                status,
                t.initiatorUserId(),
                t.sourceAccountId(),
                t.bankCode(),
                t.externalAccount(),
                t.externalName(),
                t.amount(),
                t.note(),
                t.idempotencyKey(),
                t.requestHash(),
                errorCode,
                usageDate,
                t.otpExpiresAt(),
                t.createdAt(),
                t.completedAt());
    }
}
