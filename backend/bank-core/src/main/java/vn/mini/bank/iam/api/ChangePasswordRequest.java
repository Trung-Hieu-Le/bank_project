package vn.mini.bank.iam.api;

import jakarta.validation.constraints.NotNull;
import vn.mini.bank.iam.api.validation.PasswordWithinLimit;
import vn.mini.bank.iam.api.validation.ValidPassword;

/** Body của {@code POST /auth/change-password} (API-05). {@code toString} che cả hai mật khẩu. */
public record ChangePasswordRequest(
        @NotNull(message = "REQUIRED") @PasswordWithinLimit String oldPassword,
        @NotNull(message = "REQUIRED") @ValidPassword String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[oldPassword=***, newPassword=***]";
    }
}
