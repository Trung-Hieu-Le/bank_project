package vn.mini.bank.interbank.domain;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/** Lệnh đi hoặc đến, cho tra cứu {@code ADMIN} (chỉ đọc). {@code toString()} che. */
public record AdminTransferView(
        UUID id,
        String direction,
        String status,
        String errorCode,
        String bankCode,
        String externalAccount,
        String externalName,
        Money amount,
        String note,
        String partnerTxnId,
        boolean manualReview,
        int queryAttempts,
        Instant createdAt,
        Instant completedAt) {

    @Override
    public String toString() {
        return "AdminTransferView[id=%s, status=%s]".formatted(id, status);
    }
}
