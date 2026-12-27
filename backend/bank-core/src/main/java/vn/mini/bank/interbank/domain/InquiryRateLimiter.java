package vn.mini.bank.interbank.domain;

import java.util.UUID;

/** Rate limit tra tên theo người dùng (DD §8). Fail-closed khi kho đếm lỗi. */
public interface InquiryRateLimiter {

    /**
     * Lấy một suất trong phút hiện tại.
     *
     * @throws vn.mini.bank.transfer.PolicyViolationException {@code RATE_LIMITED} (kèm retry-after)
     *     hoặc {@code SERVICE_UNAVAILABLE}
     */
    void acquire(UUID userId);
}
