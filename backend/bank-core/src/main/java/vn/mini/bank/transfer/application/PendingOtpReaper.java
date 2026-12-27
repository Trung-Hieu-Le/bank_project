package vn.mini.bank.transfer.application;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferRepository;

/**
 * Lệnh {@code PENDING_OTP} quá {@code otp_expires_at} → {@code FAILED OTP_EXPIRED} (audit actor
 * {@code SYSTEM}). Khóa dòng {@code SKIP LOCKED}, nên không đè một confirm đang chạy; trigger DB
 * chặn đè trạng thái cuối.
 */
@Component
public class PendingOtpReaper {

    private static final Logger log = LoggerFactory.getLogger(PendingOtpReaper.class);
    static final int BATCH = 100;

    private final TransferRepository transfers;
    private final AuditWriter audit;
    private final OtpStore otpStore;
    private final Clock clock;
    private final TransactionTemplate tx;

    PendingOtpReaper(
            TransferRepository transfers,
            AuditWriter audit,
            OtpStore otpStore,
            Clock clock,
            PlatformTransactionManager tm) {
        this.transfers = transfers;
        this.audit = audit;
        this.otpStore = otpStore;
        this.clock = clock;
        this.tx = new TransactionTemplate(tm);
    }

    @Scheduled(
            initialDelayString = "${transfer.reaper-interval-ms:30000}",
            fixedDelayString = "${transfer.reaper-interval-ms:30000}")
    public void scheduled() {
        try {
            sweep();
        } catch (RuntimeException e) {
            log.warn("pending otp reaper failed", e);
        }
    }

    /** Trả số lệnh đã chuyển sang {@code FAILED}. */
    public int sweep() {
        Integer n =
                tx.execute(status -> {
                    int done = 0;
                    for (var t : transfers.lockExpiredPending(clock.instant(), BATCH)) {
                        if (transfers.markFailed(t.id(), TransferErrorCode.OTP_EXPIRED.name())) {
                            audit.record(
                                    new AuditWriter.Event(
                                            "TRANSFER_FAILED",
                                            "FAILURE",
                                            null,
                                            t.id(),
                                            null,
                                            TransferErrorCode.OTP_EXPIRED.name()));
                            done++;
                        }
                    }
                    return done;
                });
        return n == null ? 0 : n;
    }
}
