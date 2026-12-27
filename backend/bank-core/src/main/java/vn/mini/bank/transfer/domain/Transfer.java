package vn.mini.bank.transfer.domain;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/** Lệnh chuyển tiền (bảng {@code transfer}). {@code initiatorUserId} null = SYSTEM (seed). */
public record Transfer(
        UUID id,
        UUID initiatorUserId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        String destinationNumber,
        Money amount,
        String note,
        TransferStatus status,
        String errorCode,
        Instant otpExpiresAt,
        Instant createdAt,
        Instant completedAt) {

    public Transfer completed(UUID destinationId, Instant at) {
        return new Transfer(
                id,
                initiatorUserId,
                sourceAccountId,
                destinationId,
                destinationNumber,
                amount,
                note,
                TransferStatus.COMPLETED,
                null,
                otpExpiresAt,
                createdAt,
                at);
    }

    public Transfer failed(String code) {
        return new Transfer(
                id,
                initiatorUserId,
                sourceAccountId,
                destinationAccountId,
                destinationNumber,
                amount,
                note,
                TransferStatus.FAILED,
                code,
                otpExpiresAt,
                createdAt,
                null);
    }
}
