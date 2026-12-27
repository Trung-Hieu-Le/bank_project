package vn.mini.bank.iam.api;

import jakarta.validation.constraints.NotNull;
import vn.mini.bank.iam.api.validation.PasswordWithinLimit;
import vn.mini.bank.iam.api.validation.ValidPhone;

/** Body của {@code POST /auth/login} (API-02). {@code toString} che SĐT và mật khẩu. */
public record LoginRequest(
        @NotNull(message = "REQUIRED") @ValidPhone String phone,
        @NotNull(message = "REQUIRED") @PasswordWithinLimit String password) {

    @Override
    public String toString() {
        return "LoginRequest[phone=***, password=***]";
    }
}
