package vn.mini.bank.iam.application;

import java.util.UUID;
import vn.mini.bank.common.logging.Masking;

/**
 * Sự kiện bảo mật (DD iam §9.2). Chỉ mang SĐT <b>đã che</b>; không có mật khẩu hay token. {@code
 * userId} null khi không biết người dùng.
 */
public record SecurityEvent(Type type, UUID userId, String phoneMasked, String detail) {

    public enum Type {
        REGISTER("SUCCESS"),
        LOGIN_SUCCESS("SUCCESS"),
        LOGIN_FAILED("FAILURE"),
        ACCOUNT_LOCKED("DENIED"),
        REFRESH_REUSE_DETECTED("DENIED"),
        PASSWORD_CHANGED("SUCCESS"),
        PASSWORD_CHANGE_REVOKE_FAILED("FAILURE"),
        ACCESS_DENIED("DENIED"),
        TOKEN_INVALID("DENIED"),
        ADMIN_SEEDED("SUCCESS");

        private final String result;

        Type(String result) {
            this.result = result;
        }

        public String result() {
            return result;
        }
    }

    public static SecurityEvent of(Type type, UUID userId) {
        return new SecurityEvent(type, userId, null, null);
    }

    /** {@code phone} dạng E.164; được che ngay tại đây. */
    public static SecurityEvent of(Type type, UUID userId, String phone) {
        return new SecurityEvent(type, userId, Masking.phone(phone), null);
    }

    public static SecurityEvent accessDenied(UUID userId, String path) {
        return new SecurityEvent(Type.ACCESS_DENIED, userId, null, path);
    }

    /** {@code reason}: expired | signature | alg | claim | malformed. */
    public static SecurityEvent tokenInvalid(String reason) {
        return new SecurityEvent(Type.TOKEN_INVALID, null, null, "reason=" + reason);
    }
}
