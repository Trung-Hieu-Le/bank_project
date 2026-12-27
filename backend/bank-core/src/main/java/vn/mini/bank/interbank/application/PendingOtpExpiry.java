package vn.mini.bank.interbank.application;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankMetrics;

/** Lệnh chờ OTP quá hạn → {@code FAILED OTP_EXPIRED}. {@code SKIP LOCKED} nên không đè confirm. */
@Component
@InterbankEnabled
public class PendingOtpExpiry {

    private static final Logger log = LoggerFactory.getLogger(PendingOtpExpiry.class);
    private static final int BATCH = 100;

    private final InterbankRepository transfers;
    private final AuditWriter audit;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final InterbankMetrics metrics;

    PendingOtpExpiry(
            InterbankRepository transfers,
            AuditWriter audit,
            Clock clock,
            PlatformTransactionManager tm,
            InterbankMetrics metrics) {
        this.metrics = metrics;
        this.transfers = transfers;
        this.audit = audit;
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
            log.warn("interbank otp expiry failed", e);
        }
    }

    /** Trả số lệnh đã chuyển sang {@code FAILED}. */
    public int sweep() {
        Integer n =
                tx.execute(status -> {
                    int done = 0;
                    for (var t : transfers.lockExpiredOtp(clock.instant(), BATCH)) {
                        if (transfers.failPendingOtp(
                                t.id(), InterbankErrorCode.OTP_EXPIRED.name())) {
                            audit.record(
                                    AuditWriter.Event.interbank(
                                            "INTERBANK_FAILED",
                                            "FAILURE",
                                            null,
                                            t.id(),
                                            null,
                                            InterbankErrorCode.OTP_EXPIRED.name()));
                            metrics.transfer("FAILED", InterbankMetrics.OUTBOUND);
                            done++;
                        }
                    }
                    return done;
                });
        return n == null ? 0 : n;
    }
}
