package vn.mini.bank.notification.domain;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/**
 * Một thông báo của chủ một tài khoản. {@code transferId} là mã lệnh: lệnh nội bộ khi {@code kind}
 * null, ngược lại là lệnh liên ngân hàng. {@code balanceAfter} là số dư của chính tài khoản đó
 * (null với sự kiện cũ); số tài khoản chỉ ở dạng đã che.
 */
public record Notification(
        UUID id,
        UUID userId,
        UUID accountId,
        UUID transferId,
        Direction direction,
        Money amount,
        Money balanceAfter,
        String note,
        String accountMasked,
        String counterpartyMasked,
        Instant occurredAt,
        boolean read,
        Kind kind) {

    /** Loại thông báo liên ngân hàng; null với lệnh nội bộ. */
    public enum Kind {
        SENT,
        REFUNDED,
        RECEIVED
    }

    public enum Direction {
        DEBIT,
        CREDIT
    }

    /** Không đưa số tiền, số dư, nội dung vào log. */
    @Override
    public String toString() {
        return "Notification[id=%s, transferId=%s, direction=%s]"
                .formatted(id, transferId, direction);
    }
}
