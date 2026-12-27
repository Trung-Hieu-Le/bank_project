package vn.mini.bank.interbank;

import java.time.Instant;
import java.util.UUID;

/**
 * Sự kiện thông báo của lệnh liên ngân hàng (DD §7), chỉ giao trong process qua event registry. Số
 * tài khoản đã che; số tiền và số dư là chuỗi VND (ADR-0001). {@code balanceAfter} null khi không
 * biết chắc số dư ngay sau giao dịch.
 */
public record InterbankNotice(
        UUID ref,
        UUID userId,
        UUID accountId,
        Kind kind,
        String amount,
        String balanceAfter,
        String accountMasked,
        String counterpartyMasked,
        String note,
        Instant occurredAt,
        String correlationId) {

    public enum Kind {
        /** Tiền đã trừ của lệnh đi (phát khi có kết quả cuối). */
        SENT,
        /** Đối tác từ chối, tiền đã hoàn. */
        REFUNDED,
        /** Lệnh đến đã ghi có. */
        RECEIVED
    }

    /** Không đưa số tiền, số dư, nội dung vào log. */
    @Override
    public String toString() {
        return "InterbankNotice[ref=%s, kind=%s]".formatted(ref, kind);
    }
}
