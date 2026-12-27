package vn.mini.bank.notification.infra;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.TransactionException;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;
import vn.mini.bank.common.error.PermanentFailureException;

/**
 * Thử lại 3 lần (cách 1 giây) rồi chuyển tin lỗi sang {@code <topic>.DLT}; không chặn partition.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "transfer.events.kafka-enabled", havingValue = "true")
class NotificationKafkaConfig {

    static final String TOPIC = "bank.transfer.completed";

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> template) {
        var handler =
                new DefaultErrorHandler(
                        new DeadLetterPublishingRecoverer(
                                template,
                                (rec, ex) ->
                                        new TopicPartition(rec.topic() + ".DLT", rec.partition())),
                        new FixedBackOff(1000L, 3));
        // Tin sai định dạng không bao giờ thành công: chuyển DLT ngay, không chặn partition.
        handler.addNotRetryableExceptions(
                IllegalArgumentException.class, tools.jackson.core.JacksonException.class);
        handler.setBackOffFunction((rec, ex) -> backOffFor(ex));
        return handler;
    }

    /**
     * DB gián đoạn: thử lại mãi, giãn dần tới 30 giây (dưới max.poll.interval), vì đẩy sang DLT là
     * mất thông báo. Trả {@code null} = dùng mặc định 3 lần.
     */
    static BackOff backOffFor(Throwable failure) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof DataIntegrityViolationException
                    || cause instanceof PermanentFailureException) {
                return null;
            }
            if (cause instanceof DataAccessException || cause instanceof TransactionException) {
                var backOff = new ExponentialBackOff(1000L, 2);
                backOff.setMaxInterval(30_000L);
                return backOff;
            }
        }
        return null;
    }

    /** Tạo topic tường minh (không dựa vào auto-create của broker, ADR-0014). */
    @Bean
    NewTopic transferCompletedTopic(
            @Value("${transfer.events.topic-partitions:3}") int partitions) {
        return TopicBuilder.name(TOPIC).partitions(partitions).replicas(1).build();
    }

    @Bean
    NewTopic transferCompletedDeadLetterTopic(
            @Value("${transfer.events.topic-partitions:3}") int partitions) {
        return TopicBuilder.name(TOPIC + ".DLT").partitions(partitions).replicas(1).build();
    }
}
