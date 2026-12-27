package vn.mini.bank.interbank.api;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.interbank.domain.InterbankTransfer;

/** Số tài khoản nhận luôn được che; số tiền là chuỗi (ADR-0001). */
record InterbankResponse(
        UUID transferRef,
        String status,
        String errorCode,
        String bankCode,
        String accountNumber,
        String accountName,
        String amount,
        String note,
        Instant createdAt,
        Instant completedAt,
        String otp) {

    static InterbankResponse from(InterbankTransfer t, String otp) {
        return new InterbankResponse(
                t.id(),
                t.status().name(),
                t.errorCode(),
                t.bankCode(),
                Masking.accountNumber(t.externalAccount()),
                t.externalName(),
                t.amount().toApiString(),
                t.note(),
                t.createdAt(),
                t.completedAt(),
                otp);
    }
}
