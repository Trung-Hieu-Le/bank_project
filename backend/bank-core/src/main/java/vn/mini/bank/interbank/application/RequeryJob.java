package vn.mini.bank.interbank.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.InterbankCommand;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankProperties;

/**
 * Truy vấn lại lệnh đi còn {@code PENDING} (FR-08, DD §6.4). Đây là đường bù cho mọi trường hợp
 * không có kết quả: đối tác timeout, mạch mở, chữ ký sai, mã không phải 200, lệnh hoặc kết quả vào
 * {@code .DLT}. Chỉ phát {@code INQUIRE} qua outbox; không đổi trạng thái và không đụng tiền, vì
 * timeout không phải thất bại. Quá số lần thì đặt {@code manual_review} và ngừng hỏi; kết quả đến
 * muộn vẫn được {@link SettleOutbound} áp.
 *
 * <p>Chạy nhiều instance an toàn: dòng được khóa {@code SKIP LOCKED}, hạn kế tiếp và sự kiện cùng
 * commit.
 */
@Component
@InterbankEnabled
public class RequeryJob {

    private static final Logger log = LoggerFactory.getLogger(RequeryJob.class);
    private static final int BATCH = 100;
    private static final long BASE_SECONDS = 30;
    private static final Duration MAX_DELAY = Duration.ofMinutes(10);

    private final InterbankRepository transfers;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final int maxAttempts;

    RequeryJob(
            InterbankRepository transfers,
            ApplicationEventPublisher events,
            Clock clock,
            PlatformTransactionManager tm,
            InterbankProperties properties) {
        this.transfers = transfers;
        this.events = events;
        this.clock = clock;
        this.tx = new TransactionTemplate(tm);
        this.maxAttempts = properties.requeryMax();
    }

    @Scheduled(
            initialDelayString = "${transfer.reaper-interval-ms:30000}",
            fixedDelayString = "${transfer.reaper-interval-ms:30000}")
    public void scheduled() {
        try {
            sweep();
        } catch (RuntimeException e) {
            log.warn("interbank requery failed", e);
        }
    }

    /** Xử lý hết lệnh đến hạn, mỗi lô một transaction; trả số lệnh đã xử lý. */
    public int sweep() {
        int total = 0;
        int done;
        do {
            done = sweepBatch();
            total += done;
        } while (done == BATCH);
        return total;
    }

    private int sweepBatch() {
        Integer n =
                tx.execute(status -> {
                    Instant now = clock.instant();
                    var due = transfers.lockDueForQuery(now, BATCH);
                    for (var order : due) {
                        if (order.attempts() >= maxAttempts) {
                            transfers.markManualReview(order.id());
                            log.warn(
                                    "interbank order needs manual review ref={} attempts={}",
                                    order.id(),
                                    order.attempts());
                        } else {
                            int attempts = order.attempts() + 1;
                            transfers.scheduleNextQuery(
                                    order.id(), attempts, now.plus(delayAfter(attempts)));
                            events.publishEvent(
                                    InterbankCommand.inquire(order.id(), order.correlationId()));
                            logInquiry(order, attempts);
                        }
                    }
                    return due.size();
                });
        return n == null ? 0 : n;
    }

    /** Dòng log mang correlationId của lệnh để tra được cùng gateway và đối tác. */
    private static void logInquiry(InterbankRepository.DueQuery order, int attempts) {
        if (order.correlationId() != null) {
            MDC.put(CorrelationIdFilter.MDC_KEY, order.correlationId());
        }
        try {
            log.info("interbank inquiry queued ref={} attempt={}", order.id(), attempts);
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
    }

    /** 30 giây × 2ⁿ, trần 10 phút. */
    static Duration delayAfter(int attempts) {
        Duration delay = Duration.ofSeconds(BASE_SECONDS << Math.min(attempts, 5));
        return delay.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : delay;
    }
}
