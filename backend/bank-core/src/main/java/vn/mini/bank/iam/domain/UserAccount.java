package vn.mini.bank.iam.domain;

import java.time.Instant;
import java.util.UUID;

/** Tài khoản người dùng. {@code toString} cố ý không chứa băm mật khẩu. */
public record UserAccount(
        UUID id,
        String phone,
        String passwordHash,
        Role role,
        UserStatus status,
        String displayName,
        Instant createdAt) {

    @Override
    public String toString() {
        return "UserAccount[id=" + id + ", role=" + role + ", status=" + status + "]";
    }
}
