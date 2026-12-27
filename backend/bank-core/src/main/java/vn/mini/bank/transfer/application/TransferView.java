package vn.mini.bank.transfer.application;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferStatus;

/** Dạng trả ra ngoài của một lệnh: số tài khoản đích luôn được che. */
public record TransferView(
        UUID transferRef,
        TransferStatus status,
        Money amount,
        UUID sourceAccountId,
        String destinationAccountMasked,
        String note,
        Instant createdAt,
        Instant completedAt,
        Instant otpExpiresAt,
        String errorCode) {

    public static TransferView from(Transfer t) {
        return new TransferView(
                t.id(),
                t.status(),
                t.amount(),
                t.sourceAccountId(),
                Masking.accountNumber(t.destinationNumber()),
                t.note(),
                t.createdAt(),
                t.completedAt(),
                t.otpExpiresAt(),
                t.errorCode());
    }
}
