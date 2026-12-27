package vn.mini.bank.iam.application;

import java.time.Duration;

/** Tham số của use case xác thực (lấy từ cấu hình ở {@code infra}). */
public record AuthSettings(
        int loginMaxFails, Duration loginLock, Duration accessTtl, Duration refreshTtl) {

    public AuthSettings {
        if (loginMaxFails < 1 || loginLock.isZero() || loginLock.isNegative()) {
            throw new IllegalArgumentException("login limits must be positive");
        }
    }
}
