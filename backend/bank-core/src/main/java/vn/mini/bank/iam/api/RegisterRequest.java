package vn.mini.bank.iam.api;

import jakarta.validation.constraints.NotNull;
import vn.mini.bank.iam.api.validation.ValidDisplayName;
import vn.mini.bank.iam.api.validation.ValidPassword;
import vn.mini.bank.iam.api.validation.ValidPhone;

/**
 * Body của {@code POST /auth/register} (API-01). Không có trường {@code role}: trường lạ trong JSON
 * bị bỏ qua nên không thể tự nâng quyền (FR-12). {@code toString} che mật khẩu và SĐT.
 */
public record RegisterRequest(
        @NotNull(message = "REQUIRED") @ValidPhone String phone,
        @NotNull(message = "REQUIRED") @ValidPassword String password,
        @ValidDisplayName String displayName) {

    @Override
    public String toString() {
        return "RegisterRequest[phone=***, password=***]";
    }
}
