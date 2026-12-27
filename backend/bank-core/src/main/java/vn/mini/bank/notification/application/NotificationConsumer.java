package vn.mini.bank.notification.application;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.transfer.TransferCompleted;

/**
 * Đường giao khi bật Kafka (ADR-0012, at-least-once). Tin sai định dạng ném exception → error
 * handler đẩy sang DLT.
 */
@Component
@ConditionalOnProperty(name = "transfer.events.kafka-enabled", havingValue = "true")
public class NotificationConsumer {

    private final NotificationRecorder recorder;
    private final JsonMapper mapper;

    NotificationConsumer(NotificationRecorder recorder, JsonMapper mapper) {
        this.recorder = recorder;
        this.mapper = mapper;
    }

    @KafkaListener(topics = "bank.transfer.completed")
    public void onTransferCompleted(ConsumerRecord<String, byte[]> record) {
        TransferCompleted event = mapper.readValue(record.value(), TransferCompleted.class);
        if (event == null) {
            throw new IllegalArgumentException("empty transfer event");
        }
        recorder.record(event);
    }
}
