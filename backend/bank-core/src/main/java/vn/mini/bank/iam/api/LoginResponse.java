package vn.mini.bank.iam.api;

import vn.mini.bank.iam.application.LoginResult;

/** Phản hồi đăng nhập (API-02). {@code toString} không chứa token. */
public record LoginResponse(
        String tokenType,
        String accessToken,
        long expiresIn,
        String refreshToken,
        long refreshExpiresIn) {

    static LoginResponse from(LoginResult r) {
        return new LoginResponse(
                "Bearer", r.accessToken(), r.expiresIn(), r.refreshToken(), r.refreshExpiresIn());
    }

    @Override
    public String toString() {
        return "LoginResponse[expiresIn=" + expiresIn + "]";
    }
}
