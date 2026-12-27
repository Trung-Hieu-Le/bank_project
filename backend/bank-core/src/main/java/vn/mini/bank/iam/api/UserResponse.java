package vn.mini.bank.iam.api;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.iam.domain.UserAccount;

/** Hồ sơ người dùng trả ra ngoài: không có băm mật khẩu, không có trạng thái nội bộ. */
public record UserResponse(
        UUID id, String phone, String displayName, String role, Instant createdAt) {

    static UserResponse from(UserAccount u) {
        return new UserResponse(u.id(), u.phone(), u.displayName(), u.role().name(), u.createdAt());
    }
}
