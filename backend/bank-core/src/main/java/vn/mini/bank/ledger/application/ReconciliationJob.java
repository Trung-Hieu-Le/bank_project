package vn.mini.bank.ledger.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.ledger.domain.LedgerRepository;
import vn.mini.bank.ledger.domain.LedgerRepository.Mismatch;

/**
 * FR-17: đối chiếu số dư từng tài khoản với tổng bút toán. Chỉ BÁO lệch (audit {@code
 * BALANCE_MISMATCH}, actor SYSTEM + metric), không tự sửa. Đọc ở {@code REPEATABLE READ} chỉ đọc
 * nên lệnh đang chạy không gây báo nhầm.
 */
@Component
public class ReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationJob.class);

    private final LedgerRepository ledger;
    private final AuditWriter audit;
    private final MeterRegistry metrics;
    private final TransactionTemplate readTx;

    ReconciliationJob(
            LedgerRepository ledger,
            AuditWriter audit,
            MeterRegistry metrics,
            PlatformTransactionManager tm) {
        this.ledger = ledger;
        this.audit = audit;
        this.metrics = metrics;
        this.readTx = new TransactionTemplate(tm);
        this.readTx.setReadOnly(true);
        this.readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Scheduled(
            initialDelayString = "${transfer.reconciliation-interval-minutes:60}",
            fixedDelayString = "${transfer.reconciliation-interval-minutes:60}",
            timeUnit = TimeUnit.MINUTES)
    public void scheduled() {
        try {
            run();
        } catch (RuntimeException e) {
            log.warn("reconciliation failed", e);
        }
    }

    /** Trả các tài khoản lệch (rỗng = khớp). */
    public List<Mismatch> run() {
        List<Mismatch> found = readTx.execute(s -> ledger.findBalanceMismatches());
        if (found == null) {
            return List.of();
        }
        for (Mismatch m : found) {
            metrics.counter("transfer_balance_mismatch_total").increment();
            log.error("balance mismatch account={}", m.accountId());
            audit.recordIndependent(
                    new AuditWriter.Event(
                            "BALANCE_MISMATCH",
                            "FAILURE",
                            null,
                            null,
                            null,
                            "account="
                                    + m.accountId()
                                    + " diff="
                                    + m.balance().subtract(m.ledgerSum())));
        }
        return found;
    }
}
