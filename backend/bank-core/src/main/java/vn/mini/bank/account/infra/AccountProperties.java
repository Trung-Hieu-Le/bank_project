package vn.mini.bank.account.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình tập trung của feature mở tài khoản (DD open-account §8). Giá trị mặc định nằm ở {@code
 * application.yml}; giá trị không hợp lệ thì ứng dụng không khởi động.
 */
@ConfigurationProperties("account")
public record AccountProperties(
        int maxPerUser,
        int openRateLimitPerHour,
        int numberRetries,
        int idempotencyTtlHours,
        int lockTimeoutMs,
        String store) {

    public AccountProperties {
        if (maxPerUser < 1
                || openRateLimitPerHour < 1
                || numberRetries < 1
                || idempotencyTtlHours < 1
                || lockTimeoutMs < 1) {
            throw new IllegalArgumentException("account.* phải là số nguyên >= 1");
        }
        if (!"redis".equals(store) && !"memory".equals(store)) {
            throw new IllegalArgumentException("ACCOUNT_STORE phải là redis hoặc memory");
        }
    }
}
