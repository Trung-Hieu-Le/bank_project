package vn.mini.bank.iam.application;

/** Cổng ghi sự kiện bảo mật: audit, metric và log (DD iam §7, §9.2). Cài đặt ở {@code infra}. */
public interface SecurityEventPublisher {

    /**
     * Ghi trong transaction của người gọi: lỗi ghi audit làm rollback cả nghiệp vụ; metric chỉ tăng
     * sau khi commit.
     */
    void record(SecurityEvent event);

    /** Ghi độc lập: lỗi ghi audit chỉ được log, không làm sai kết quả nghiệp vụ. */
    void publish(SecurityEvent event);

    /** Mọi phiên vừa bị thu hồi mà không có sự kiện riêng: đóng kết nối đang mở. */
    void sessionsRevoked(java.util.UUID userId);

    /** Đăng nhập bị từ chối vì đang khóa: chỉ metric, không ghi từng dòng (tránh phình bảng). */
    void loginRejectedWhileLocked();

    /** Kho phiên (Redis) lỗi: chỉ metric. */
    void sessionStoreError();
}
