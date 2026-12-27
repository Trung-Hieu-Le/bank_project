package vn.mini.bank.transfer.domain;

import java.util.UUID;

/**
 * Rate limit và khóa chuyển tiền (FR-12, FR-15), lưu ở Redis hoặc bộ nhớ. Mọi lỗi hạ tầng → {@link
 * TransferException} {@code SERVICE_UNAVAILABLE} (fail-closed).
 */
public interface TransferGuard {

    /** Đang khóa → {@code TRANSFER_LOCKED} (kèm Retry-After). Chỉ đọc. */
    void checkNotLocked(UUID userId);

    /** Lấy một suất trong phút hiện tại; vượt hạn → {@code RATE_LIMITED} (kèm Retry-After). */
    void acquireRateSlot(UUID userId);

    /**
     * Tăng bộ đếm lần thử OTP TRƯỚC khi so (F3). Đang khóa → {@code TRANSFER_LOCKED}. Trả số lần
     * thử tính cả lần này; bằng ngưỡng tối đa nghĩa là lần này mà sai thì khóa.
     */
    int acquireOtpAttempt(UUID userId);

    /** Xóa bộ đếm sau khi nhập đúng. */
    void clearOtpFailures(UUID userId);
}
