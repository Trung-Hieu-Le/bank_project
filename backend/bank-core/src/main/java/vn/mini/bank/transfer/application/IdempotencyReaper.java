package vn.mini.bank.transfer.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.transfer.domain.TransferRepository;

/**
 * Dọn bản ghi idempotency (ADR-0003): {@code IN_PROGRESS} treo quá hạn → nếu đã gắn lệnh thì hoàn
 * tất theo trạng thái lệnh hiện tại, chưa gắn thì xóa (có điều kiện); {@code DONE} hết hạn → xóa
 * theo lô. Mỗi lần quét là một transaction; {@code SKIP LOCKED} cho phép nhiều instance chạy song
 * song.
 */
@Component
public class IdempotencyReaper {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyReaper.class);
    static final int BATCH = 100;

    private final IdempotencyStore store;
    private final TransferRepository transfers;
    private final TransferSettings settings;
    private final TransactionTemplate tx;

    IdempotencyReaper(
            IdempotencyStore store,
            TransferRepository transfers,
            TransferSettings settings,
            PlatformTransactionManager tm) {
        this.tx = new TransactionTemplate(tm);
        this.store = store;
        this.transfers = transfers;
        this.settings = settings;
    }

    @Scheduled(
            initialDelayString = "${transfer.reaper-interval-ms:30000}",
            fixedDelayString = "${transfer.reaper-interval-ms:30000}")
    public void scheduled() {
        try {
            sweep();
        } catch (RuntimeException e) {
            log.warn("idempotency reaper failed", e);
        }
    }

    /** Trả số bản ghi đã xử lý (treo + hết hạn). */
    public int sweep() {
        Integer n = tx.execute(status -> sweepInTx());
        return n == null ? 0 : n;
    }

    private int sweepInTx() {
        int n = 0;
        for (var r : store.lockStale(settings.idempotencyStale(), BATCH)) {
            if (r.transferRef() == null) {
                n += store.deleteStaleUnattached(r.principalId(), r.key()) ? 1 : 0;
                continue;
            }
            var t = transfers.findById(r.transferRef());
            if (t.isPresent()) {
                n +=
                        store.completeStale(
                                        r.principalId(),
                                        r.key(),
                                        TransferResult.httpStatusOf(t.get()),
                                        "{\"transferRef\":\"" + t.get().id() + "\"}")
                                ? 1
                                : 0;
            }
        }
        n += store.deleteExpiredDone(BATCH);
        return n;
    }
}
