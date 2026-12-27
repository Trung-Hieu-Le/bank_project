package vn.mini.bank.notification.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.notification.domain.Notification;
import vn.mini.bank.notification.domain.NotificationNotFoundException;
import vn.mini.bank.notification.domain.NotificationRepository;
import vn.mini.bank.realtime.Realtime;

/** Xem và đánh dấu đã đọc; luôn theo {@code userId} của người gọi. */
@Service
public class NotificationQueryService {

    private static final Logger log = LoggerFactory.getLogger(NotificationQueryService.class);

    private final NotificationRepository notifications;
    private final MeterRegistry meters;
    private final Realtime realtime;

    NotificationQueryService(
            NotificationRepository notifications, MeterRegistry meters, Realtime realtime) {
        this.realtime = realtime;
        this.notifications = notifications;
        this.meters = meters;
    }

    public record Page(
            List<Notification> items, int page, int size, boolean hasNext, long unreadCount) {}

    @Transactional(readOnly = true)
    public Page list(UUID userId, int page, int size) {
        var rows = notifications.findByUser(userId, size + 1, (long) page * size);
        boolean hasNext = rows.size() > size;
        return new Page(
                hasNext ? rows.subList(0, size) : rows,
                page,
                size,
                hasNext,
                notifications.countUnread(userId));
    }

    @Transactional
    public void markRead(UUID userId, UUID id) {
        if (!notifications.markRead(userId, id)) {
            meters.counter("notification_access_denied_total").increment();
            log.warn("notification not found for caller notificationId={}", id);
            throw new NotificationNotFoundException();
        }
        // Các tab khác của cùng người dùng cập nhật số chưa đọc.
        realtime.notificationsChanged(userId);
    }

    @Transactional
    public void markAllRead(UUID userId) {
        notifications.markAllRead(userId);
        realtime.notificationsChanged(userId);
    }
}
