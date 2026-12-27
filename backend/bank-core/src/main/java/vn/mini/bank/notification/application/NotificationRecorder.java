package vn.mini.bank.notification.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.account.AccountQueries.AccountSummary;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.InterbankNotice;
import vn.mini.bank.notification.domain.Notification;
import vn.mini.bank.notification.domain.Notification.Direction;
import vn.mini.bank.notification.domain.NotificationRepository;
import vn.mini.bank.realtime.Realtime;
import vn.mini.bank.transfer.TransferCompleted;

/**
 * Tạo thông báo từ {@code TransferCompleted} (DD §3, §6): hai dòng của một lệnh ghi trong một
 * transaction, khử trùng theo {@code (transferId, accountId)}. Lỗi ném ra ngoài để Kafka thử lại
 * hoặc publication ở lại chưa hoàn tất. Mỗi dòng chỉ nhận số dư của chính tài khoản đó.
 */
@Service
public class NotificationRecorder {

    private static final Logger log = LoggerFactory.getLogger(NotificationRecorder.class);

    private final AccountQueries accounts;
    private final NotificationRepository notifications;
    private final MeterRegistry meters;
    private final Realtime realtime;

    NotificationRecorder(
            AccountQueries accounts,
            NotificationRepository notifications,
            MeterRegistry meters,
            Realtime realtime) {
        this.realtime = realtime;
        this.accounts = accounts;
        this.notifications = notifications;
        this.meters = meters;
    }

    @Transactional
    public void record(TransferCompleted event) {
        guarded(event.correlationId(), event.transferId(), () -> write(event));
    }

    /** Một dòng cho mỗi (lệnh liên ngân hàng, tài khoản, loại); số tài khoản đã che sẵn. */
    @Transactional
    public void record(InterbankNotice notice) {
        guarded(notice.correlationId(), notice.ref(), () -> write(notice));
    }

    private void write(InterbankNotice n) {
        if (n.ref() == null
                || n.userId() == null
                || n.accountId() == null
                || n.kind() == null
                || n.amount() == null
                || n.occurredAt() == null) {
            throw new IllegalArgumentException("incomplete interbank notice");
        }
        Notification notification =
                new Notification(
                        UUID.randomUUID(),
                        n.userId(),
                        n.accountId(),
                        n.ref(),
                        n.kind() == InterbankNotice.Kind.SENT ? Direction.DEBIT : Direction.CREDIT,
                        Money.of(n.amount(), "VND").requirePositive(),
                        n.balanceAfter() == null ? null : Money.of(n.balanceAfter(), "VND"),
                        n.note(),
                        n.accountMasked(),
                        n.counterpartyMasked(),
                        n.occurredAt(),
                        false,
                        Notification.Kind.valueOf(n.kind().name()));
        if (notifications.insertIfAbsent(notification)) {
            realtime.notificationsChanged(n.userId());
            meters.counter("notification_sent_total").increment();
            log.info("notification created interbankRef={} kind={}", n.ref(), n.kind());
        } else {
            meters.counter("notification_duplicate_total").increment();
            log.info("notification duplicate ignored interbankRef={}", n.ref());
        }
    }

    private void guarded(String correlationId, UUID transferId, Runnable write) {
        if (correlationId != null) {
            MDC.put(CorrelationIdFilter.MDC_KEY, Masking.sanitize(correlationId, 64));
        }
        try {
            write.run();
        } catch (RuntimeException e) {
            meters.counter("notification_failed_total").increment();
            // Chỉ loại lỗi: thông điệp của exception có thể mang dữ liệu của sự kiện.
            log.warn(
                    "notification failed transferId={} error={}",
                    transferId,
                    e.getClass().getSimpleName());
            throw e;
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
    }

    private void write(TransferCompleted e) {
        if (e.transferId() == null
                || e.sourceAccountId() == null
                || e.destinationAccountId() == null
                || e.amount() == null
                || e.currency() == null
                || e.completedAt() == null) {
            throw new IllegalArgumentException("incomplete transfer event");
        }
        Money amount = Money.of(e.amount(), e.currency()).requirePositive();
        AccountSummary source = account(e.sourceAccountId());
        AccountSummary destination = account(e.destinationAccountId());
        int expected = 0;
        int inserted = 0;
        // Thứ tự cố định DEBIT rồi CREDIT: hai lần giao song song không deadlock.
        if (source.ownerId() != null) {
            expected++;
            inserted +=
                    insert(e, Direction.DEBIT, source, destination, amount, e.sourceBalanceAfter());
        }
        if (destination.ownerId() != null) {
            expected++;
            inserted +=
                    insert(
                            e,
                            Direction.CREDIT,
                            destination,
                            source,
                            amount,
                            e.destinationBalanceAfter());
        }
        if (inserted > 0) {
            meters.counter("notification_sent_total").increment(inserted);
            log.info("notification created transferId={}", e.transferId());
        } else if (expected > 0) {
            meters.counter("notification_duplicate_total").increment();
            log.info("notification duplicate ignored transferId={}", e.transferId());
        }
    }

    private int insert(
            TransferCompleted e,
            Direction direction,
            AccountSummary own,
            AccountSummary counterparty,
            Money amount,
            String balanceAfter) {
        boolean inserted =
                notifications.insertIfAbsent(
                        new Notification(
                                UUID.randomUUID(),
                                own.ownerId(),
                                own.id(),
                                e.transferId(),
                                direction,
                                amount,
                                balanceAfter == null ? null : Money.of(balanceAfter, e.currency()),
                                e.note(),
                                Masking.accountNumber(own.accountNumber()),
                                Masking.accountNumber(counterparty.accountNumber()),
                                e.completedAt(),
                                false,
                                null));
        if (inserted) {
            realtime.notificationsChanged(own.ownerId());
        }
        return inserted ? 1 : 0;
    }

    private AccountSummary account(UUID id) {
        return accounts.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("unknown account"));
    }
}
