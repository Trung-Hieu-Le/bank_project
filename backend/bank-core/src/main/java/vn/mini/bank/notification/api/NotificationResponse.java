package vn.mini.bank.notification.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.notification.domain.Notification;

/**
 * {@code balanceAfter} và {@code note} luôn có khóa (null khi không có), khác mặc định non_empty.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
record NotificationResponse(
        UUID id,
        UUID transferRef,
        String direction,
        String amount,
        String currency,
        String balanceAfter,
        String note,
        String accountMasked,
        String counterpartyMasked,
        Instant occurredAt,
        boolean read,
        @JsonInclude(JsonInclude.Include.NON_NULL) String kind) {

    static NotificationResponse from(Notification n) {
        return new NotificationResponse(
                n.id(),
                n.transferId(),
                n.direction().name(),
                n.amount().toApiString(),
                n.amount().currency().getCurrencyCode(),
                n.balanceAfter() == null ? null : n.balanceAfter().toApiString(),
                n.note(),
                n.accountMasked(),
                n.counterpartyMasked(),
                n.occurredAt(),
                n.read(),
                n.kind() == null ? null : n.kind().name());
    }
}
