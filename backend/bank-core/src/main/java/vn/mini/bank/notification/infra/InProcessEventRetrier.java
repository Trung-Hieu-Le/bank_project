package vn.mini.bank.notification.infra;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.modulith.events.core.TargetEventPublication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.mini.bank.notification.application.InProcessNotificationListener;

/**
 * Phát lại thông báo chưa tạo được khi tắt Kafka (DD §7). CHỈ chọn publication của listener trong
 * process: publication gửi Kafka cũng chưa hoàn tất nhưng không có broker để gửi.
 */
@Component
@ConditionalOnProperty(
        name = "transfer.events.kafka-enabled",
        havingValue = "false",
        matchIfMissing = true)
class InProcessEventRetrier {

    private static final Logger log = LoggerFactory.getLogger(InProcessEventRetrier.class);

    private final IncompleteEventPublications incomplete;
    private final Duration olderThan;

    InProcessEventRetrier(
            IncompleteEventPublications incomplete,
            @Value("${transfer.events.retry-older-than-seconds:60}") long olderThanSeconds) {
        this.incomplete = incomplete;
        this.olderThan = Duration.ofSeconds(olderThanSeconds);
    }

    @Scheduled(
            initialDelayString = "${transfer.events.retry-interval-seconds:30}000",
            fixedDelayString = "${transfer.events.retry-interval-seconds:30}000")
    void retry() {
        Instant before = Instant.now().minus(olderThan);
        try {
            incomplete.resubmitIncompletePublications(p -> isDue(p, before));
        } catch (RuntimeException e) {
            log.warn("in-process notification retry failed: {}", e.getClass().getSimpleName());
        }
    }

    private static boolean isDue(EventPublication publication, Instant before) {
        return publication instanceof TargetEventPublication target
                && InProcessNotificationListener.ID.equals(target.getTargetIdentifier().getValue())
                && publication.getLastPublicationDate().isBefore(before);
    }
}
