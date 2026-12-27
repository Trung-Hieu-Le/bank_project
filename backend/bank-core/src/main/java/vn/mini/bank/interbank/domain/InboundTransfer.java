package vn.mini.bank.interbank.domain;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/**
 * Một lệnh đến, ghi thẳng ở trạng thái cuối. {@code errorCode} null nghĩa là đã ghi có ({@code
 * accountId} khác null); ngược lại là bị từ chối, không có bút toán và {@code accountId} để trống.
 * Số tài khoản, tên người gửi và nội dung là dữ liệu nhạy cảm: {@code toString()} che.
 */
public record InboundTransfer(
        UUID id,
        String bankCode,
        String partnerTxnId,
        UUID accountId,
        String accountNumber,
        String senderName,
        Money amount,
        String note,
        String errorCode,
        Instant createdAt) {

    public boolean accepted() {
        return errorCode == null;
    }

    @Override
    public String toString() {
        return "InboundTransfer[id=%s, errorCode=%s]".formatted(id, errorCode);
    }
}
