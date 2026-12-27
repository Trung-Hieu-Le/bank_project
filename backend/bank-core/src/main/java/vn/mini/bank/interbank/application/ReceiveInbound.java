package vn.mini.bank.interbank.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.account.AccountBalances.LockedAccount;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.account.AccountQueries.AccountSummary;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.InterbankNotice;
import vn.mini.bank.interbank.domain.InboundTransfer;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankMetrics;
import vn.mini.bank.interbank.infra.InterbankProperties;
import vn.mini.bank.ledger.LedgerPosting;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.Entry;
import vn.mini.bank.ledger.LedgerPosting.PostingKind;
import vn.mini.bank.transfer.TransferPolicy;

/**
 * Nhận lệnh đến (DD §3, §6.3), một transaction. Mỗi (ngân hàng gửi, mã giao dịch đối tác) chỉ được
 * quyết định một lần: khử trùng nằm ở {@code uq_ib_inbound}, chỉ bên chèn được dòng lệnh mới ghi
 * tiền. Thứ tự khóa: tài khoản bù trừ và tài khoản đích theo id, rồi mới chèn lệnh. Không tính hạn
 * mức ngày. Vượt trần mỗi lệnh đến thì từ chối trước khi tra tài khoản.
 *
 * <p>VÙNG NHẠY CẢM (tiền vào, khóa, transaction): đổi thứ tự câu lệnh là đổi thiết kế.
 */
@Service
@InterbankEnabled
public class ReceiveInbound {

    static final String UNKNOWN_BENEFICIARY = "BENEFICIARY_NOT_FOUND";
    static final String ACCOUNT_REJECTED = "ACCOUNT_REJECTED";
    static final String OVER_LIMIT = "AMOUNT_LIMIT_EXCEEDED";

    /** Yêu cầu đã qua kiểm định dạng; {@code note}, {@code senderName} rỗng là {@code null}. */
    public record Request(
            String bankCode,
            String partnerTxnId,
            String accountNumber,
            Money amount,
            String note,
            String senderName) {

        @Override
        public String toString() {
            return "Request[redacted]";
        }
    }

    public enum Outcome {
        ACCEPTED,
        REJECTED,
        /** Mã giao dịch đã dùng cho nội dung khác: không quyết định gì, không ghi tiền. */
        CONFLICT
    }

    public record Decision(Outcome outcome, String reasonCode) {}

    private static final Logger log = LoggerFactory.getLogger(ReceiveInbound.class);

    private final InterbankRepository transfers;
    private final AccountQueries accounts;
    private final AccountBalances balances;
    private final LedgerPosting ledger;
    private final TransferPolicy policy;
    private final AuditWriter audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final BigDecimal maxAmount;
    private final InterbankMetrics metrics;

    ReceiveInbound(
            InterbankRepository transfers,
            AccountQueries accounts,
            AccountBalances balances,
            LedgerPosting ledger,
            TransferPolicy policy,
            AuditWriter audit,
            ApplicationEventPublisher events,
            Clock clock,
            InterbankProperties properties,
            InterbankMetrics metrics) {
        this.metrics = metrics;
        this.transfers = transfers;
        this.accounts = accounts;
        this.balances = balances;
        this.ledger = ledger;
        this.policy = policy;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.maxAmount = properties.inboundMaxPerTxn();
    }

    @Transactional
    public Decision receive(Request request) {
        policy.applyTransactionTimeouts();
        var known = transfers.findInbound(request.bankCode(), request.partnerTxnId());
        if (known.isPresent()) {
            return replay(known.get(), request);
        }

        String rejected = null;
        LockedAccount target = null;
        boolean overLimit = request.amount().amount().compareTo(maxAmount) > 0;
        UUID targetId =
                overLimit
                        ? null
                        : accounts.findByNumber(request.accountNumber())
                                .filter(a -> !a.system())
                                .map(AccountSummary::id)
                                .orElse(null);
        if (overLimit) {
            rejected = OVER_LIMIT;
        } else if (targetId == null) {
            rejected = UNKNOWN_BENEFICIARY;
        } else {
            target = lock(targetId);
            if (!target.active()
                    || !target.currency().equals(request.amount().currency().getCurrencyCode())) {
                rejected = ACCOUNT_REJECTED;
            }
        }

        var order =
                new InboundTransfer(
                        UUID.randomUUID(),
                        request.bankCode(),
                        request.partnerTxnId(),
                        rejected == null ? targetId : null,
                        request.accountNumber(),
                        request.senderName(),
                        request.amount(),
                        request.note(),
                        rejected,
                        clock.instant());
        if (!transfers.insertInboundIfAbsent(order)) {
            // Request song song cùng mã đã commit trước: trả quyết định của nó, không ghi gì.
            return replay(
                    transfers.findInbound(request.bankCode(), request.partnerTxnId()).orElseThrow(),
                    request);
        }
        String status = rejected == null ? "COMPLETED" : "FAILED";
        metrics.transfer(status, InterbankMetrics.INBOUND);
        log.info("interbank inbound decided ref={} status={}", order.id(), status);
        if (rejected != null) {
            record("INTERBANK_REJECTED_INBOUND", "FAILURE", null, order, rejected);
            return new Decision(Outcome.REJECTED, rejected);
        }
        book(order);
        record("INTERBANK_RECEIVED", "SUCCESS", target.ownerId(), order, null);
        notice(order, target);
        return new Decision(Outcome.ACCEPTED, null);
    }

    /**
     * {@code target} là số dư đọc dưới khóa trước khi ghi có. Không biết số tài khoản người gửi.
     */
    private void notice(InboundTransfer t, LockedAccount target) {
        events.publishEvent(
                new InterbankNotice(
                        t.id(),
                        target.ownerId(),
                        target.id(),
                        InterbankNotice.Kind.RECEIVED,
                        t.amount().toApiString(),
                        target.balance().plus(t.amount()).toApiString(),
                        Masking.accountNumber(t.accountNumber()),
                        t.bankCode(),
                        t.note(),
                        t.createdAt(),
                        CorrelationIdFilter.current()));
    }

    private LockedAccount lock(UUID targetId) {
        List<LockedAccount> locked = balances.lockForUpdate(targetId, OutboundLedger.CLEARING_ID);
        return locked.stream().filter(a -> a.id().equals(targetId)).findFirst().orElseThrow();
    }

    /** Bù trừ nợ, khách có; số dư bù trừ được phép âm. */
    private void book(InboundTransfer t) {
        UUID clearing = OutboundLedger.CLEARING_ID;
        ledger.postInterbank(
                t.id(),
                PostingKind.ORIGINAL,
                List.of(
                        new Entry(clearing, Direction.DEBIT, t.amount()),
                        new Entry(t.accountId(), Direction.CREDIT, t.amount())));
        balances.debit(clearing, t.amount());
        balances.credit(t.accountId(), t.amount());
    }

    private Decision replay(InboundTransfer stored, Request request) {
        boolean same =
                stored.accountNumber().equals(request.accountNumber())
                        && stored.amount().equals(request.amount())
                        && Objects.equals(stored.note(), request.note())
                        && Objects.equals(stored.senderName(), request.senderName());
        if (!same) {
            log.warn("security_event=INTERBANK_INBOUND_MISMATCH ref={}", stored.id());
            metrics.security(InterbankMetrics.INBOUND_MISMATCH);
            record("INTERBANK_INBOUND_MISMATCH", "DENIED", null, stored, null);
            return new Decision(Outcome.CONFLICT, null);
        }
        return new Decision(
                stored.accepted() ? Outcome.ACCEPTED : Outcome.REJECTED, stored.errorCode());
    }

    /** Chi tiết audit chỉ có mã ngân hàng, số tài khoản đã che và mã lý do. */
    private void record(
            String type, String result, UUID userId, InboundTransfer t, String reasonCode) {
        String detail = t.bankCode() + " " + Masking.accountNumber(t.accountNumber());
        audit.record(
                AuditWriter.Event.interbank(
                        type,
                        result,
                        userId,
                        t.id(),
                        null,
                        reasonCode == null ? detail : detail + " " + reasonCode));
    }
}
