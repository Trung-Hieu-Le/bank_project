package vn.mini.bank.transfer;

/**
 * Vi phạm quy tắc dùng chung của {@link TransferPolicy}; module gọi tự đổi sang lỗi API của mình.
 */
public class PolicyViolationException extends RuntimeException {

    public enum Reason {
        TRANSFER_LOCKED,
        RATE_LIMITED,
        OTP_INVALID,
        SERVICE_UNAVAILABLE
    }

    private final Reason reason;
    private final long retryAfterSeconds;

    public PolicyViolationException(Reason reason, long retryAfterSeconds) {
        super(reason.name());
        this.reason = reason;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Reason reason() {
        return reason;
    }

    /** 0 = không có {@code Retry-After}. */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
