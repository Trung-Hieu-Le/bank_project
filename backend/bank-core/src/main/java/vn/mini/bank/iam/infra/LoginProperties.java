package vn.mini.bank.iam.infra;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Giới hạn đăng nhập sai (FR-09): mặc định 5 lần, khóa 900 giây. */
@ConfigurationProperties("iam.login")
public record LoginProperties(int maxFails, long lockSeconds) {

    public LoginProperties {
        if (maxFails < 1 || lockSeconds < 1) {
            throw new IllegalArgumentException("LOGIN_MAX_FAILS và LOGIN_LOCK_SECONDS phải ≥ 1");
        }
    }

    Duration lock() {
        return Duration.ofSeconds(lockSeconds);
    }
}
