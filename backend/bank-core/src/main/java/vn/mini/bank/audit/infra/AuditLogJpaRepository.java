package vn.mini.bank.audit.infra;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface AuditLogJpaRepository extends JpaRepository<AuditLogEntity, UUID> {}
