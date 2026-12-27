package vn.mini.bank.transfer.application;

import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * Kết quả tạo/xác nhận lệnh: HTTP status theo trạng thái lệnh; {@code replayed} = trả lại từ
 * idempotency; {@code otp} chỉ khác null khi {@code TRANSFER_OTP_EXPOSE=true} (demo/test).
 */
public record TransferResult(int httpStatus, TransferView view, boolean replayed, String otp) {

    public static int httpStatusOf(Transfer t) {
        return t.status() == TransferStatus.COMPLETED
                ? 200
                : t.status() == TransferStatus.PENDING_OTP ? 202 : 422;
    }

    static TransferResult of(Transfer t, boolean replayed) {
        return new TransferResult(httpStatusOf(t), TransferView.from(t), replayed, null);
    }

    @Override
    public String toString() {
        return "TransferResult[httpStatus=" + httpStatus + ", replayed=" + replayed + "]";
    }
}
