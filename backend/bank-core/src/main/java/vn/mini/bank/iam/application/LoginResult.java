package vn.mini.bank.iam.application;

/** Kết quả đăng nhập. {@code toString} không chứa token. */
public record LoginResult(
        String accessToken, long expiresIn, String refreshToken, long refreshExpiresIn) {

    @Override
    public String toString() {
        return "LoginResult[expiresIn="
                + expiresIn
                + ", refreshExpiresIn="
                + refreshExpiresIn
                + "]";
    }
}
