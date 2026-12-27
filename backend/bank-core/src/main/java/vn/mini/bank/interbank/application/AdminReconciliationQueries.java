package vn.mini.bank.interbank.application;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.interbank.domain.ReconciliationItem;
import vn.mini.bank.interbank.domain.ReconciliationRepository;
import vn.mini.bank.interbank.infra.InterbankEnabled;

/** Điểm lệch còn mở cho {@code ADMIN} (FR-14). Mỗi lần gọi có audit. */
@Service
@InterbankEnabled
public class AdminReconciliationQueries {

    public record Page(List<ReconciliationItem> items, boolean hasNext) {}

    private final ReconciliationRepository repository;
    private final AuditWriter audit;

    AdminReconciliationQueries(ReconciliationRepository repository, AuditWriter audit) {
        this.repository = repository;
        this.audit = audit;
    }

    public Page list(int page, int size, UUID adminId, String clientIp) {
        var rows = repository.openItems((long) page * size, size + 1);
        audit.recordIndependent(
                AuditWriter.Event.interbank(
                        "INTERBANK_ADMIN_VIEW",
                        "SUCCESS",
                        adminId,
                        null,
                        clientIp,
                        "RECONCILIATION page=" + page + " size=" + size));
        boolean more = rows.size() > size;
        return new Page(more ? rows.subList(0, size) : rows, more);
    }
}
