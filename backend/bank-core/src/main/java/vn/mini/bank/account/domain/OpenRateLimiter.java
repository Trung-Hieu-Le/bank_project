package vn.mini.bank.account.domain;

import java.util.UUID;

/** Rate limit mở tài khoản theo người dùng (DD D4). Fail-closed khi kho lưu lỗi. */
public interface OpenRateLimiter {

    /** Độ dài cửa sổ rate limit (giờ); dùng chung cho mọi cài đặt. */
    long WINDOW_SECONDS = 3600;

    /**
     * Đếm một lần mở.
     *
     * @throws AccountException {@code RATE_LIMITED} (kèm retry-after) hoặc {@code
     *     SERVICE_UNAVAILABLE} khi kho lưu lỗi
     */
    void acquire(UUID userId);
}
