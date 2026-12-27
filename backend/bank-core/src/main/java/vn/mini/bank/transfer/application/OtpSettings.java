package vn.mini.bank.transfer.application;

import java.time.Duration;

/** Cấu hình OTP/khóa/rate limit (DD §8). {@code expose} chỉ true ở demo/test. */
public record OtpSettings(
        int maxFails, Duration lock, Duration ttl, boolean expose, int rateLimitPerMinute) {}
