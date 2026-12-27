package vn.mini.bank.account.domain;

/** Mã lỗi ổn định của mở tài khoản kèm HTTP status (DD open-account §4). */
public enum AccountErrorCode {
    IDEMPOTENCY_KEY_INVALID(400),
    UNAUTHENTICATED(401),
    ACCOUNT_NOT_FOUND(404),
    ACCOUNT_LIMIT_REACHED(409),
    RATE_LIMITED(429),
    SERVICE_UNAVAILABLE(503),
    INTERNAL_ERROR(500);

    private final int httpStatus;

    AccountErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
