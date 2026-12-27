package vn.mini.bank.transfer.domain;

/** Hạn mức (FR-04, FR-14) đọc từ cấu hình; đơn vị VND. */
public record TransferLimits(long maxPerTransfer, long maxPerDay, long otpThreshold) {

    /** Phần nguyên tối đa của {@code NUMERIC(19,4)}. */
    public static final long SCHEMA_MAX_EXCLUSIVE = 1_000_000_000_000_000L;

    public TransferLimits {
        if (maxPerTransfer < 1
                || maxPerDay < maxPerTransfer
                || otpThreshold < 1
                || maxPerDay >= SCHEMA_MAX_EXCLUSIVE) {
            throw new IllegalArgumentException("invalid transfer limits");
        }
    }
}
