package vn.mini.bank.notification.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import vn.mini.bank.transfer.TransferCompleted;

/**
 * Đường giao khi tắt Kafka (profile demo): Modulith gọi sau commit, bất đồng bộ; lỗi thì
 * publication ở lại chưa hoàn tất và {@code InProcessEventRetrier} phát lại.
 */
@Component
@ConditionalOnProperty(
        name = "transfer.events.kafka-enabled",
        havingValue = "false",
        matchIfMissing = true)
public class InProcessNotificationListener {

    /** Định danh cố định trong {@code event_publication.listener_id}: đổi tên lớp không làm kẹt. */
    public static final String ID = "notification.transfer-completed";

    private final NotificationRecorder recorder;

    InProcessNotificationListener(NotificationRecorder recorder) {
        this.recorder = recorder;
    }

    @ApplicationModuleListener(id = ID)
    void on(TransferCompleted event) {
        recorder.record(event);
    }
}
