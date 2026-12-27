package vn.mini.bank.account.domain;

import java.util.Objects;

/** Lỗi nghiệp vụ của mở tài khoản; thông báo cố định theo mã, không chứa giá trị người nhập. */
public class AccountException extends RuntimeException {

    private final AccountErrorCode code;
    private final long retryAfterSeconds;

    public AccountException(AccountErrorCode code) {
        this(code, 0);
    }

    /** {@code retryAfterSeconds} &gt; 0 → API trả header {@code Retry-After}. */
    public AccountException(AccountErrorCode code, long retryAfterSeconds) {
        super(Objects.requireNonNull(code).name());
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public AccountErrorCode code() {
        return code;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
