package vn.mini.bank.transfer.domain;

import java.util.Objects;

/** Lỗi nghiệp vụ của chuyển tiền; thông báo cố định theo mã, không chứa giá trị người dùng nhập. */
public class TransferException extends RuntimeException {

    private final TransferErrorCode code;
    private final long retryAfterSeconds;

    public TransferException(TransferErrorCode code) {
        this(code, 0);
    }

    /** {@code retryAfterSeconds} &gt; 0 → API trả header {@code Retry-After}. */
    public TransferException(TransferErrorCode code, long retryAfterSeconds) {
        super(Objects.requireNonNull(code).name());
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public TransferErrorCode code() {
        return code;
    }

    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
