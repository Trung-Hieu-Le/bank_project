package vn.mini.bank.audit.infra;

import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.common.web.CorrelationIdFilter;

/**
 * Ghi {@code audit_log} qua Spring Data JPA (ADR-0013); mọi giá trị là tham số, chuỗi tự do được
 * làm sạch và cắt đúng độ dài cột.
 */
@Repository
class JpaAuditWriter implements AuditWriter {

    private final AuditLogJpaRepository repo;

    JpaAuditWriter(AuditLogJpaRepository repo) {
        this.repo = repo;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Event event) {
        insert(event);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(Event event) {
        insert(event);
    }

    private void insert(Event e) {
        // saveAndFlush: INSERT ngay trong method (lỗi DB lộ ở đây, không đợi commit)
        repo.saveAndFlush(
                new AuditLogEntity(
                        UUID.randomUUID(),
                        Masking.sanitize(e.eventType(), 40),
                        e.result(),
                        e.userId(),
                        CorrelationIdFilter.current(),
                        Masking.sanitize(e.detail(), 200),
                        e.transferId(),
                        Masking.sanitize(e.clientIp(), 45),
                        Masking.sanitize(e.phoneMasked(), 20),
                        e.interbankTransferId()));
    }
}
