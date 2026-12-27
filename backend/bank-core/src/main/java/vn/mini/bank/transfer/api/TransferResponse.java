package vn.mini.bank.transfer.api;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.transfer.application.TransferView;

/** Số tiền là chuỗi (ADR-0001); số tài khoản đích luôn được che. Trường null bị bỏ khỏi JSON. */
record TransferResponse(
        UUID transferRef,
        String status,
        String amount,
        UUID sourceAccountId,
        String destinationAccountMasked,
        String note,
        Instant createdAt,
        Instant completedAt,
        Instant otpExpiresAt,
        String errorCode,
        String otp) {

    static TransferResponse from(TransferView v) {
        return from(v, null);
    }

    static TransferResponse from(TransferView v, String otp) {
        return new TransferResponse(
                v.transferRef(),
                v.status().name(),
                v.amount().toApiString(),
                v.sourceAccountId(),
                v.destinationAccountMasked(),
                v.note(),
                v.createdAt(),
                v.completedAt(),
                v.otpExpiresAt(),
                v.errorCode(),
                otp);
    }
}
