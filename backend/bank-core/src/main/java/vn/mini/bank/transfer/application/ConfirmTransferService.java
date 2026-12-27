package vn.mini.bank.transfer.application;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.account.AccountQueries.AccountSummary;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;
import vn.mini.bank.transfer.domain.TransferRepository;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * UC-03 xác nhận OTP (DD §6.3). KHÔNG {@code @Transactional}: transaction tiền nằm ở {@code
 * TransferMoneyExecutor.confirm}; audit lỗi OTP ghi SAU khi transaction đó đã rollback. Bộ đếm lỗi
 * được reset ngay khi OTP đúng (trong transaction, xem executor); xóa OTP sau commit; lỗi Redis ở
 * bước này không đổi kết quả (tiền đã đi).
 */
@Service
public class ConfirmTransferService {

    private static final Logger log = LoggerFactory.getLogger(ConfirmTransferService.class);

    private final TransferRepository transfers;
    private final AccountQueries accounts;
    private final TransferMoneyExecutor executor;
    private final TransferGuard guard;
    private final OtpStore otpStore;
    private final OtpSettings otpSettings;
    private final AuditWriter audit;

    ConfirmTransferService(
            TransferRepository transfers,
            AccountQueries accounts,
            TransferMoneyExecutor executor,
            TransferGuard guard,
            OtpStore otpStore,
            OtpSettings otpSettings,
            AuditWriter audit) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.executor = executor;
        this.guard = guard;
        this.otpStore = otpStore;
        this.otpSettings = otpSettings;
        this.audit = audit;
    }

    public TransferResult confirm(UUID userId, UUID ref, String otp, String clientIp) {
        Transfer t =
                transfers
                        .findById(ref)
                        .orElseThrow(
                                () -> new TransferException(TransferErrorCode.TRANSFER_NOT_FOUND));
        if (!userId.equals(t.initiatorUserId())) {
            audit.recordIndependent(
                    new AuditWriter.Event(
                            "TRANSFER_ACCESS_DENIED", "DENIED", userId, ref, clientIp, null));
            throw new TransferException(TransferErrorCode.TRANSFER_NOT_FOUND);
        }
        if (t.status() != TransferStatus.PENDING_OTP) {
            return TransferResult.of(t, false);
        }
        guard.checkNotLocked(userId);
        UUID dstId =
                accounts.findByNumber(t.destinationNumber()).map(AccountSummary::id).orElse(null);
        Transfer done;
        try {
            done = executor.confirm(userId, ref, otp, dstId, clientIp);
        } catch (OtpRejectedException e) {
            audit.recordIndependent(
                    new AuditWriter.Event(
                            "TRANSFER_OTP_WRONG", "FAILURE", userId, ref, clientIp, null));
            if (e.locked()) {
                audit.recordIndependent(
                        new AuditWriter.Event(
                                "TRANSFER_LOCKED", "DENIED", userId, ref, clientIp, null));
                throw new TransferException(
                        TransferErrorCode.TRANSFER_LOCKED, otpSettings.lock().toSeconds());
            }
            throw new TransferException(TransferErrorCode.OTP_INVALID);
        } catch (TransferException e) {
            throw e;
        } catch (RuntimeException e) {
            // Lỗi tạm (lock_timeout, DB, Redis): đã rollback, giữ OTP, báo 503 như DD §4.
            log.warn("transfer confirm failed transiently: {}", e.getClass().getSimpleName());
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
        if (done.status() == TransferStatus.COMPLETED) {
            try {
                otpStore.delete(ref);
            } catch (RuntimeException e) {
                log.warn("otp cleanup failed after commit: {}", e.getClass().getSimpleName());
            }
        }
        return TransferResult.of(done, false);
    }
}
