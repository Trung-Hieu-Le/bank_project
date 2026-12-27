package vn.mini.bank.transfer.infra;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gửi lại các sự kiện outbox chưa hoàn tất (Kafka lỗi/ngừng). Tiền không bị ảnh hưởng: sự kiện nằm
 * trong {@code event_publication} từ cùng transaction với bút toán. Giao at-least-once, consumer
 * khử trùng.
 */
@Component
@ConditionalOnProperty(name = "transfer.events.kafka-enabled", havingValue = "true")
class OutboxRetrier {

    private static final Logger log = LoggerFactory.getLogger(OutboxRetrier.class);

    private final IncompleteEventPublications incomplete;
    private final Duration olderThan;

    OutboxRetrier(
            IncompleteEventPublications incomplete,
            JdbcClient jdbc,
            MeterRegistry meters,
            @Value("${transfer.events.retry-older-than-seconds:60}") long olderThanSeconds) {
        this.incomplete = incomplete;
        this.olderThan = Duration.ofSeconds(olderThanSeconds);
        Gauge.builder(
                        "outbox_pending",
                        () ->
                                jdbc.sql(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " completion_date IS NULL")
                                        .query(Long.class)
                                        .single())
                .register(meters);
    }

    @Scheduled(
            initialDelayString = "${transfer.events.retry-interval-seconds:30}000",
            fixedDelayString = "${transfer.events.retry-interval-seconds:30}000")
    void retry() {
        try {
            incomplete.resubmitIncompletePublicationsOlderThan(olderThan);
        } catch (RuntimeException e) {
            log.warn("outbox retry failed: {}", e.toString());
        }
    }
}
