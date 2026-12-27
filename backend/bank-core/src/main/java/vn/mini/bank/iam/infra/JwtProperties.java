package vn.mini.bank.iam.infra;

import java.time.Duration;
import java.util.Base64;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Cấu hình JWT (DD §8). Khóa HS256 ở dạng Base64, giải mã phải ≥ 32 byte; thiếu hoặc ngắn thì ứng
 * dụng <b>không khởi động</b>. Thông báo lỗi và {@code toString} không bao giờ chứa khóa.
 */
@ConfigurationProperties("iam.jwt")
public record JwtProperties(
        String signingKey,
        String issuer,
        String audience,
        long accessTtlSeconds,
        long refreshTtlSeconds) {

    static final int MIN_KEY_BYTES = 32;

    public JwtProperties {
        if (signingKey == null || signingKey.isBlank()) {
            throw new IllegalArgumentException("JWT_SIGNING_KEY chưa cấu hình");
        }
        byte[] key = decode(signingKey);
        if (key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException(
                    "JWT_SIGNING_KEY phải giải mã ra ít nhất " + MIN_KEY_BYTES + " byte");
        }
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("JWT_ISSUER và JWT_AUDIENCE là bắt buộc");
        }
        if (accessTtlSeconds <= 0 || refreshTtlSeconds <= 0) {
            throw new IllegalArgumentException("TTL của token phải dương");
        }
    }

    SecretKey secretKey() {
        return new SecretKeySpec(decode(signingKey), "HmacSHA256");
    }

    Duration accessTtl() {
        return Duration.ofSeconds(accessTtlSeconds);
    }

    Duration refreshTtl() {
        return Duration.ofSeconds(refreshTtlSeconds);
    }

    private static byte[] decode(String base64) {
        try {
            return Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            // Không đính kèm e: thông điệp của nó có thể trích đoạn đầu vào.
            throw new IllegalArgumentException("JWT_SIGNING_KEY không phải Base64 hợp lệ");
        }
    }

    @Override
    public String toString() {
        return "JwtProperties[issuer=" + issuer + ", audience=" + audience + "]";
    }
}
