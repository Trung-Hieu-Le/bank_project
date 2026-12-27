package vn.mini.bank.iam.domain;

import java.time.Duration;

/** Tài khoản/SĐT đang bị khóa đăng nhập; {@code retryAfter} luôn dương. */
public class AccountLockedException extends IamException {

    private final Duration retryAfter;

    public AccountLockedException(Duration retryAfter) {
        super(IamErrorCode.ACCOUNT_LOCKED);
        this.retryAfter =
                retryAfter.isNegative() || retryAfter.isZero() ? Duration.ofSeconds(1) : retryAfter;
    }

    /** Số giây làm tròn lên, tối thiểu 1. */
    public long retryAfterSeconds() {
        return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
    }
}
