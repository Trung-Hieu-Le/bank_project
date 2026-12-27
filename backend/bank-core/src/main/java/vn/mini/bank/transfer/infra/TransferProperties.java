package vn.mini.bank.transfer.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Cấu hình transfer (DD §8). Giá trị không hợp lệ → không khởi động. */
@ConfigurationProperties("transfer")
public record TransferProperties(
        long maxPerTransfer,
        long maxPerDay,
        long otpThreshold,
        int idempotencyTtlHours,
        int idempotencyStaleSeconds,
        int txTimeoutSeconds,
        int lockTimeoutMs,
        int rateLimitPerMinute,
        int otpMaxFails,
        int lockSeconds,
        int otpTtlSeconds,
        boolean otpExpose,
        String otpHmacSecret,
        String store,
        int reconciliationIntervalMinutes) {

    public TransferProperties {
        if (idempotencyTtlHours < 1
                || idempotencyStaleSeconds < 1
                || txTimeoutSeconds < 1
                || lockTimeoutMs < 1
                || rateLimitPerMinute < 1
                || otpMaxFails < 1
                || lockSeconds < 1
                || otpTtlSeconds < 1
                || reconciliationIntervalMinutes < 1
                || txTimeoutSeconds >= idempotencyStaleSeconds) {
            throw new IllegalArgumentException(
                    "transfer timeouts invalid (tx-timeout phải < idempotency-stale)");
        }
    }
}
