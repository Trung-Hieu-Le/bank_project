package vn.mini.bank.transfer;

import java.time.Instant;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;

/**
 * Sự kiện phát ra (qua outbox) khi một lệnh chuyển hoàn tất. Khi bật externalization, Modulith gửi
 * JSON tới {@link #TOPIC} với key = transferId (cùng lệnh → cùng partition).
 *
 * <p>Chứa số dư sau giao dịch của cả hai tài khoản và nội dung chuyển tiền: dữ liệu nhạy cảm, không
 * log. {@link #toString()} che các trường này vì Modulith có thể đưa sự kiện vào log khi listener
 * lỗi. Người nhận sự kiện không được để bên này thấy số dư của bên kia.
 */
@Externalized(TransferCompleted.TOPIC + "::#{#this.transferId().toString()}")
public record TransferCompleted(
        UUID transferId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        String amount,
        String currency,
        Instant completedAt,
        String correlationId,
        String sourceBalanceAfter,
        String destinationBalanceAfter,
        String note) {

    /**
     * amount là chuỗi thập phân (ADR-0001), không bao giờ là số JSON. {@code correlationId} lấy từ
     * request hoàn tất lệnh. Bản ghi outbox cũ không có {@code correlationId}, hai số dư và {@code
     * note} nên đọc ra null.
     */
    public static TransferCompleted of(
            UUID transferId,
            UUID src,
            UUID dst,
            Money amount,
            Instant completedAt,
            Money sourceBalanceAfter,
            Money destinationBalanceAfter,
            String note) {
        return new TransferCompleted(
                transferId,
                src,
                dst,
                amount.amount().toPlainString(),
                amount.currency().getCurrencyCode(),
                completedAt,
                CorrelationIdFilter.current(),
                sourceBalanceAfter == null ? null : sourceBalanceAfter.toApiString(),
                destinationBalanceAfter == null ? null : destinationBalanceAfter.toApiString(),
                note);
    }

    @Override
    public String toString() {
        return "TransferCompleted[transferId=%s, completedAt=%s, correlationId=%s]"
                .formatted(transferId, completedAt, correlationId);
    }

    public static final String TOPIC = "bank.transfer.completed";
}
