package vn.mini.bank.transfer.domain;

/**
 * Mã lỗi ổn định của feature chuyển tiền kèm HTTP status (DD §4). {@code failsOrder} = true: lỗi
 * nghiệp vụ làm lệnh thành {@code FAILED} và mã được lưu ở {@code transfer.error_code}.
 */
public enum TransferErrorCode {
    MALFORMED_REQUEST(400, false),
    VALIDATION_ERROR(400, false),
    IDEMPOTENCY_KEY_INVALID(400, false),
    OTP_INVALID(400, false),
    ACCOUNT_NOT_FOUND(404, false),
    TRANSFER_NOT_FOUND(404, false),
    REQUEST_IN_PROGRESS(409, false),
    IDEMPOTENCY_KEY_REUSED(422, false),
    INSUFFICIENT_FUNDS(422, true),
    PER_TRANSFER_LIMIT_EXCEEDED(422, true),
    DAILY_LIMIT_EXCEEDED(422, true),
    SOURCE_ACCOUNT_INACTIVE(422, true),
    DESTINATION_NOT_AVAILABLE(422, true),
    SAME_ACCOUNT(422, true),
    CURRENCY_MISMATCH(422, true),
    OTP_EXPIRED(422, true),
    OTP_NOT_SUPPORTED_YET(422, false),
    TRANSFER_LOCKED(423, false),
    RATE_LIMITED(429, false),
    UNAUTHENTICATED(401, false),
    FORBIDDEN(403, false),
    SERVICE_UNAVAILABLE(503, false),
    INTERNAL_ERROR(500, false);

    private final int httpStatus;
    private final boolean failsOrder;

    TransferErrorCode(int httpStatus, boolean failsOrder) {
        this.httpStatus = httpStatus;
        this.failsOrder = failsOrder;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public boolean failsOrder() {
        return failsOrder;
    }
}
