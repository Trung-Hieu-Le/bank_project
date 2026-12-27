package vn.mini.bank.interbank.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/** Một lệnh đi. Số tài khoản ngoài và nội dung là dữ liệu nhạy cảm: {@code toString()} che. */
public record InterbankTransfer(
        UUID id,
        Status status,
        UUID initiatorUserId,
        UUID sourceAccountId,
        String bankCode,
        String externalAccount,
        String externalName,
        Money amount,
        String note,
        String idempotencyKey,
        String requestHash,
        String errorCode,
        LocalDate usageDate,
        Instant otpExpiresAt,
        Instant createdAt,
        Instant completedAt) {

    public enum Status {
        PENDING_OTP,
        PENDING,
        COMPLETED,
        FAILED
    }

    @Override
    public String toString() {
        return "InterbankTransfer[id=%s, status=%s]".formatted(id, status);
    }
}
