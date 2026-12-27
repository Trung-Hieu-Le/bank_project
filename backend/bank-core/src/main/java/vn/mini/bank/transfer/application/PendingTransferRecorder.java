package vn.mini.bank.transfer.application;

import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.transfer.domain.TransactionGuards;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferRepository;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * T-Create-Pending: fence → INSERT {@code transfer} ở {@code PENDING_OTP} → audit. Không đụng tiền.
 * OTP đã nằm ở Redis trước đó (D4).
 */
@Service
class PendingTransferRecorder {

    private final TransactionGuards guards;
    private final IdempotencyStore idempotency;
    private final TransferRepository transfers;
    private final AuditWriter audit;
    private final AccountBalances balances;
    private final Clock clock;

    PendingTransferRecorder(
            TransactionGuards guards,
            IdempotencyStore idempotency,
            TransferRepository transfers,
            AuditWriter audit,
            AccountBalances balances,
            Clock clock) {
        this.guards = guards;
        this.idempotency = idempotency;
        this.transfers = transfers;
        this.audit = audit;
        this.balances = balances;
        this.clock = clock;
    }

    @Transactional
    Transfer create(CreateTransfer c, Instant otpExpiresAt) {
        guards.applyTimeouts();
        if (!idempotency.attachTransfer(
                c.initiatorUserId(), c.idempotencyKey(), c.attemptId(), c.transferId())) {
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
        // CHECK ck_transfer_distinct: đích trùng nguồn để NULL, bước xác nhận sẽ báo SAME_ACCOUNT.
        var dest =
                c.sourceAccountId().equals(c.destinationAccountId())
                        ? null
                        : c.destinationAccountId();
        // FK của INSERT khóa KEY SHARE nguồn→đích, ngược thứ tự id của T-Money → deadlock: khóa
        // trước.
        balances.lockForUpdate(c.sourceAccountId(), dest != null ? dest : c.sourceAccountId());
        Transfer t =
                new Transfer(
                        c.transferId(),
                        c.initiatorUserId(),
                        c.sourceAccountId(),
                        dest,
                        c.destinationNumber(),
                        c.amount(),
                        c.note(),
                        TransferStatus.PENDING_OTP,
                        null,
                        otpExpiresAt,
                        clock.instant(),
                        null);
        transfers.insert(t);
        audit.record(
                new AuditWriter.Event(
                        "TRANSFER_OTP_ISSUED",
                        "SUCCESS",
                        c.initiatorUserId(),
                        t.id(),
                        c.clientIp(),
                        null));
        return t;
    }
}
