package vn.mini.bank.notification.application;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import vn.mini.bank.interbank.InterbankNotice;

/**
 * Thông báo liên ngân hàng (FR-13): luôn giao trong process, sau commit. Lỗi thì publication ở lại
 * chưa hoàn tất và {@code OutboxRetrier} phát lại (liên ngân hàng chỉ chạy khi bật Kafka).
 */
@Component
public class InterbankNoticeListener {

    /** Định danh cố định trong {@code event_publication.listener_id}. */
    public static final String ID = "notification.interbank-notice";

    private final NotificationRecorder recorder;

    InterbankNoticeListener(NotificationRecorder recorder) {
        this.recorder = recorder;
    }

    @ApplicationModuleListener(id = ID)
    void on(InterbankNotice notice) {
        recorder.record(notice);
    }
}
