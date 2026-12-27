package vn.mini.bank.notification.domain;

import java.util.List;
import java.util.UUID;

/** Mọi thao tác đọc/sửa của người dùng đều nhận {@code userId} và lọc theo nó (S01). */
public interface NotificationRepository {

    /**
     * @return false nếu đã có thông báo cho {@code (transferId, accountId, kind)}.
     */
    boolean insertIfAbsent(Notification notification);

    /** Mới nhất trước. */
    List<Notification> findByUser(UUID userId, int limit, long offset);

    long countUnread(UUID userId);

    /**
     * @return false nếu không tồn tại hoặc không phải của {@code userId}.
     */
    boolean markRead(UUID userId, UUID id);

    void markAllRead(UUID userId);
}
