package vn.mini.bank.interbank.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.account.AccountBalances.LockedAccount;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.InterbankNotice;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.domain.InterbankTransfer;
import vn.mini.bank.interbank.domain.InterbankTransfer.Status;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankMetrics;
import vn.mini.bank.ledger.LedgerPosting;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.Entry;
import vn.mini.bank.ledger.LedgerPosting.PostingKind;
import vn.mini.bank.realtime.Realtime;
import vn.mini.bank.transfer.TransferPolicy;

/**
 * Áp kết quả của đối tác vào lệnh đi (DD §6.2), một transaction. Thứ tự khóa: dòng lệnh → {@code
 * daily_usage} → {@code account} theo id. Chỉ lệnh {@code PENDING} đổi được; kết quả lặp lại bị bỏ
 * qua, kết quả mâu thuẫn chỉ được ghi audit, không đụng tiền.
 *
 * <p>VÙNG NHẠY CẢM (hoàn tiền): đổi thứ tự câu lệnh là đổi thiết kế.
 */
@Service
@InterbankEnabled
class SettleOutbound {

    static final String REJECTED_CODE = "PARTNER_REJECTED";

    private static final Logger log = LoggerFactory.getLogger(SettleOutbound.class);

    private final InterbankRepository transfers;
    private final TransferPolicy policy;
    private final AccountBalances balances;
    private final AccountQueries accounts;
    private final ApplicationEventPublisher events;
    private final LedgerPosting ledger;
    private final AuditWriter audit;
    private final Realtime realtime;
    private final Clock clock;
    private final InterbankMetrics metrics;

    SettleOutbound(
            InterbankRepository transfers,
            TransferPolicy policy,
            AccountBalances balances,
            AccountQueries accounts,
            ApplicationEventPublisher events,
            LedgerPosting ledger,
            AuditWriter audit,
            Realtime realtime,
            Clock clock,
            InterbankMetrics metrics) {
        this.metrics = metrics;
        this.transfers = transfers;
        this.policy = policy;
        this.balances = balances;
        this.accounts = accounts;
        this.events = events;
        this.ledger = ledger;
        this.audit = audit;
        this.realtime = realtime;
        this.clock = clock;
    }

    @Transactional
    public void settle(UUID ref, boolean success, String partnerTxnId, String reasonCode) {
        policy.applyTransactionTimeouts();
        InterbankTransfer t =
                transfers
                        .findByIdForUpdate(ref)
                        .orElseThrow(
                                () -> new IllegalArgumentException("result for unknown order"));
        if (t.status() != Status.PENDING) {
            ignoreOrFlag(t, success);
            return;
        }
        if (success) {
            Instant now = clock.instant();
            require(transfers.markCompleted(ref, partnerTxnId, now));
            record("INTERBANK_COMPLETED", "SUCCESS", t, null);
            // Số dư ngay sau khi trừ (lúc tạo lệnh) không được lưu: để trống, không đoán.
            notice(t, InterbankNotice.Kind.SENT, null, now);
        } else {
            Money balanceAfter = refund(t);
            require(transfers.markRejected(ref, partnerTxnId));
            record(
                    "INTERBANK_REFUNDED",
                    "SUCCESS",
                    t,
                    reasonCode == null ? REJECTED_CODE : REJECTED_CODE + ":" + reasonCode);
            // F3: người dùng thấy cả khoản đã trừ lẫn khoản hoàn.
            notice(t, InterbankNotice.Kind.SENT, null, t.createdAt());
            notice(t, InterbankNotice.Kind.REFUNDED, balanceAfter, clock.instant());
        }
        Status now = success ? Status.COMPLETED : Status.FAILED;
        metrics.transfer(now.name(), InterbankMetrics.OUTBOUND);
        log.info("interbank order settled ref={} status={}", ref, now);
        realtime.interbankChanged(t.initiatorUserId(), ref);
    }

    private void notice(
            InterbankTransfer t, InterbankNotice.Kind kind, Money balanceAfter, Instant at) {
        String own =
                accounts.findById(t.sourceAccountId())
                        .orElseThrow(() -> new IllegalStateException("source account missing"))
                        .accountNumber();
        events.publishEvent(
                new InterbankNotice(
                        t.id(),
                        t.initiatorUserId(),
                        t.sourceAccountId(),
                        kind,
                        t.amount().toApiString(),
                        balanceAfter == null ? null : balanceAfter.toApiString(),
                        Masking.accountNumber(own),
                        t.bankCode() + " " + Masking.accountNumber(t.externalAccount()),
                        t.note(),
                        at,
                        CorrelationIdFilter.current()));
    }

    /**
     * Hoàn cả khi tài khoản nguồn đã đóng; số dư bù trừ được phép âm (DD §6.2).
     *
     * @return số dư tài khoản nguồn ngay sau khi hoàn
     */
    private Money refund(InterbankTransfer t) {
        UUID clearing = OutboundLedger.CLEARING_ID;
        policy.refundDailyUsage(t.initiatorUserId(), t.usageDate(), t.amount().amount());
        Money before =
                balances.lockForUpdate(t.sourceAccountId(), clearing).stream()
                        .filter(a -> a.id().equals(t.sourceAccountId()))
                        .map(LockedAccount::balance)
                        .findFirst()
                        .orElseThrow();
        ledger.postInterbank(
                t.id(),
                PostingKind.REVERSAL,
                List.of(
                        new Entry(clearing, Direction.DEBIT, t.amount()),
                        new Entry(t.sourceAccountId(), Direction.CREDIT, t.amount())));
        balances.debit(clearing, t.amount());
        balances.credit(t.sourceAccountId(), t.amount());
        return before.plus(t.amount());
    }

    private void ignoreOrFlag(InterbankTransfer t, boolean success) {
        boolean duplicate =
                success
                        ? t.status() == Status.COMPLETED
                        : t.status() == Status.FAILED && REJECTED_CODE.equals(t.errorCode());
        if (duplicate) {
            log.info("duplicate interbank result ignored ref={}", t.id());
            return;
        }
        log.error(
                "security_event=INTERBANK_RESULT_CONFLICT ref={} status={} success={}",
                t.id(),
                t.status(),
                success);
        metrics.security(InterbankMetrics.RESULT_CONFLICT);
        record("INTERBANK_RESULT_CONFLICT", "DENIED", t, success ? "SUCCESS" : "REJECTED");
    }

    private void record(String type, String result, InterbankTransfer t, String detail) {
        audit.record(
                AuditWriter.Event.interbank(
                        type, result, t.initiatorUserId(), t.id(), null, detail));
    }

    private static void require(boolean updated) {
        if (!updated) {
            throw new IllegalStateException("transfer no longer pending");
        }
    }
}
