package vn.mini.bank.audit.infra;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

/**
 * Ánh xạ chỉ-ghi bảng {@code audit_log} (ADR-0013). {@code occurred_at} không ánh xạ (DB tự đặt mặc
 * định). Trigger ở DB chặn UPDATE/DELETE. Luôn "mới" để dùng persist, không SELECT trước.
 */
@Entity
@Immutable
@Table(name = "audit_log")
class AuditLogEntity implements Persistable<UUID> {

    @Id private UUID id;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(nullable = false)
    private String result;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "correlation_id", nullable = false)
    private String correlationId;

    private String detail;

    @Column(name = "transfer_id")
    private UUID transferId;

    @Column(name = "interbank_transfer_id")
    private UUID interbankTransferId;

    @Column(name = "client_ip")
    private String clientIp;

    @Column(name = "phone_masked")
    private String phoneMasked;

    @Transient private boolean isNew = true;

    protected AuditLogEntity() {}

    AuditLogEntity(
            UUID id,
            String eventType,
            String result,
            UUID userId,
            String correlationId,
            String detail,
            UUID transferId,
            String clientIp,
            String phoneMasked,
            UUID interbankTransferId) {
        this.id = id;
        this.interbankTransferId = interbankTransferId;
        this.eventType = eventType;
        this.result = result;
        this.userId = userId;
        this.correlationId = correlationId;
        this.detail = detail;
        this.transferId = transferId;
        this.clientIp = clientIp;
        this.phoneMasked = phoneMasked;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @jakarta.persistence.PostPersist
    @jakarta.persistence.PostLoad
    void markNotNew() {
        this.isNew = false;
    }
}
