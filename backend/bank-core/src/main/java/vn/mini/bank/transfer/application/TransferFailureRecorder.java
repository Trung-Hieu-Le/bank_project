package vn.mini.bank.transfer.application;

import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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
 * T-Fail (chỉ đường tạo): chạy SAU khi T-Money đã rollback, ở transaction riêng. Fence có điều kiện
 * {@code attempt_id} + {@code transfer_ref IS NULL}: 0 dòng → không ghi gì, 503 (D9).
 */
@Service
class TransferFailureRecorder {

    private final TransactionGuards guards;
    private final vn.mini.bank.common.idempotency.IdempotencyStore idempotency;
    private final TransferRepository transfers;
    private final AuditWriter audit;
    private final AccountBalances balances;
    private final Clock clock;

    TransferFailureRecorder(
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

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    Transfer record(CreateTransfer c, TransferErrorCode code) {
        guards.applyTimeouts();
        if (!idempotency.attachTransfer(
                c.initiatorUserId(), c.idempotencyKey(), c.attemptId(), c.transferId())) {
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
        // SAME_ACCOUNT: CHECK ck_transfer_distinct không cho đích trùng nguồn → để NULL.
        var dest = code == TransferErrorCode.SAME_ACCOUNT ? null : c.destinationAccountId();
        lockAccountsInOrder(c, dest);
        Transfer t =
                new Transfer(
                        c.transferId(),
                        c.initiatorUserId(),
                        c.sourceAccountId(),
                        dest,
                        c.destinationNumber(),
                        c.amount(),
                        c.note(),
                        TransferStatus.FAILED,
                        code.name(),
                        null,
                        clock.instant(),
                        null);
        transfers.insert(t);
        boolean limit =
                code == TransferErrorCode.PER_TRANSFER_LIMIT_EXCEEDED
                        || code == TransferErrorCode.DAILY_LIMIT_EXCEEDED;
        audit.record(
                new AuditWriter.Event(
                        limit ? "TRANSFER_LIMIT_EXCEEDED" : "TRANSFER_FAILED",
                        limit ? "DENIED" : "FAILURE",
                        c.initiatorUserId(),
                        t.id(),
                        c.clientIp(),
                        code.name()));
        return t;
    }

    /**
     * FK của INSERT transfer khóa KEY SHARE nguồn rồi đích, ngược thứ tự {@code id} của T-Money →
     * deadlock. Khóa trước theo {@code ORDER BY id} để mọi đường cùng thứ tự.
     */
    private void lockAccountsInOrder(CreateTransfer c, java.util.UUID dest) {
        balances.lockForUpdate(c.sourceAccountId(), dest != null ? dest : c.sourceAccountId());
    }
}
