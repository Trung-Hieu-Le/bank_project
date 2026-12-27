package vn.mini.bank.transfer.api;

import vn.mini.bank.transfer.domain.TransferErrorCode;

/** Thông báo cố định theo mã lỗi (không chứa giá trị người dùng nhập). */
final class Messages {

    private Messages() {}

    static String of(TransferErrorCode code) {
        return switch (code) {
            case MALFORMED_REQUEST -> "Yêu cầu không hợp lệ";
            case VALIDATION_ERROR -> "Dữ liệu không hợp lệ";
            case IDEMPOTENCY_KEY_INVALID -> "Idempotency-Key thiếu hoặc sai định dạng";
            case OTP_INVALID -> "Mã OTP không đúng";
            case ACCOUNT_NOT_FOUND -> "Không tìm thấy tài khoản";
            case TRANSFER_NOT_FOUND -> "Không tìm thấy lệnh chuyển tiền";
            case REQUEST_IN_PROGRESS -> "Yêu cầu đang được xử lý, vui lòng thử lại sau";
            case IDEMPOTENCY_KEY_REUSED -> "Idempotency-Key đã dùng cho nội dung khác";
            case INSUFFICIENT_FUNDS -> "Số dư không đủ";
            case PER_TRANSFER_LIMIT_EXCEEDED -> "Vượt hạn mức mỗi lệnh";
            case DAILY_LIMIT_EXCEEDED -> "Vượt hạn mức trong ngày";
            case SOURCE_ACCOUNT_INACTIVE -> "Tài khoản nguồn không hoạt động";
            case DESTINATION_NOT_AVAILABLE -> "Tài khoản đích không khả dụng";
            case SAME_ACCOUNT -> "Tài khoản nguồn và đích trùng nhau";
            case CURRENCY_MISMATCH -> "Khác loại tiền tệ";
            case OTP_EXPIRED -> "Mã OTP đã hết hạn";
            case OTP_NOT_SUPPORTED_YET -> "Số tiền cần xác nhận OTP, chức năng chưa sẵn sàng";
            case TRANSFER_LOCKED -> "Chuyển tiền tạm thời bị khóa do nhập sai OTP nhiều lần";
            case RATE_LIMITED -> "Quá nhiều yêu cầu, vui lòng thử lại sau";
            case UNAUTHENTICATED -> "Chưa xác thực hoặc phiên không hợp lệ";
            case FORBIDDEN -> "Không đủ quyền";
            case SERVICE_UNAVAILABLE -> "Dịch vụ tạm thời không khả dụng, vui lòng thử lại sau";
            case INTERNAL_ERROR -> "Lỗi hệ thống";
        };
    }
}
