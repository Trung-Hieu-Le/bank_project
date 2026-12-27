package vn.mini.bank.iam.api;

/** Body của {@code POST /auth/logout} (API-04). {@code allSessions} thiếu = false. */
public record LogoutRequest(String refreshToken, Boolean allSessions) {

    @Override
    public String toString() {
        return "LogoutRequest[refreshToken=***, allSessions=" + allSessions + "]";
    }
}
