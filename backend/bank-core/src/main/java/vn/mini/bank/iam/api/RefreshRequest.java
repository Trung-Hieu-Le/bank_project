package vn.mini.bank.iam.api;

/**
 * Body của {@code POST /auth/refresh} (API-03). Không gắn validation: token sai định dạng là 401,
 * không phải {@code VALIDATION_ERROR} (DD V-RT). {@code toString} che token.
 */
public record RefreshRequest(String refreshToken) {

    @Override
    public String toString() {
        return "RefreshRequest[refreshToken=***]";
    }
}
