package vn.mini.bank.interbank.domain;

/** Mã lỗi API (DD §4). {@code message} cố định, không chứa giá trị người dùng nhập. */
public enum InterbankErrorCode {
    VALIDATION_ERROR(400, "Dữ liệu không hợp lệ"),
    IDEMPOTENCY_KEY_INVALID(400, "Idempotency-Key không hợp lệ"),
    OTP_INVALID(400, "Mã OTP không đúng"),
    ACCOUNT_NOT_FOUND(404, "Không tìm thấy tài khoản"),
    TRANSFER_NOT_FOUND(404, "Không tìm thấy lệnh chuyển"),
    BENEFICIARY_NOT_FOUND(404, "Không tìm thấy tài khoản người nhận"),
    IDEMPOTENCY_KEY_REUSED(422, "Idempotency-Key đã dùng cho nội dung khác"),
    BANK_NOT_SUPPORTED(422, "Ngân hàng không được hỗ trợ"),
    INSUFFICIENT_FUNDS(422, "Số dư không đủ"),
    PER_TRANSFER_LIMIT_EXCEEDED(422, "Vượt hạn mức mỗi lệnh"),
    DAILY_LIMIT_EXCEEDED(422, "Vượt hạn mức trong ngày"),
    SOURCE_ACCOUNT_INACTIVE(422, "Tài khoản nguồn không hoạt động"),
    OTP_EXPIRED(422, "Mã OTP đã hết hạn"),
    TRANSFER_LOCKED(423, "Chức năng chuyển tiền đang bị khóa tạm"),
    RATE_LIMITED(429, "Thao tác quá nhanh, thử lại sau"),
    PARTNER_UNAVAILABLE(503, "Ngân hàng đối tác tạm thời không phản hồi"),
    SERVICE_UNAVAILABLE(503, "Dịch vụ tạm thời không khả dụng");

    private final int httpStatus;
    private final String message;

    InterbankErrorCode(int httpStatus, String message) {
        this.httpStatus = httpStatus;
        this.message = message;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String message() {
        return message;
    }
}
