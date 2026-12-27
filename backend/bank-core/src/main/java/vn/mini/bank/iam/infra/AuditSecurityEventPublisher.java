package vn.mini.bank.iam.infra;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.iam.application.SecurityEvent;
import vn.mini.bank.iam.application.SecurityEventPublisher;
import vn.mini.bank.realtime.Realtime;

/** Ghi {@code audit_log} qua module audit, tăng metric {@code iam_*}, log (DD iam §9.2). */
@Component
class AuditSecurityEventPublisher implements SecurityEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(AuditSecurityEventPublisher.class);

    private final AuditWriter audit;
    private final Realtime realtime;
    private final MeterRegistry meters;
    private final EventThrottle tokenInvalid;

    AuditSecurityEventPublisher(
            AuditWriter audit, MeterRegistry meters, Clock clock, Realtime realtime) {
        this.realtime = realtime;
        this.audit = audit;
        this.meters = meters;
        this.tokenInvalid = new EventThrottle(clock, Duration.ofMinutes(1));
    }

    @Override
    public void record(SecurityEvent event) {
        audit.record(row(event));
        closeSockets(event);
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        count(event);
                        logEvent(event);
                    }
                });
    }

    @Override
    public void publish(SecurityEvent event) {
        closeSockets(event);
        count(event);
        logEvent(event);
        if (event.type() == SecurityEvent.Type.TOKEN_INVALID
                && !tokenInvalid.tryAcquire(event.detail())) {
            return;
        }
        try {
            audit.recordIndependent(row(event));
        } catch (RuntimeException e) {
            // Không log message: có thể chứa dữ liệu của dòng audit.
            log.error(
                    "Security audit write failed: type={} error={}",
                    event.type(),
                    e.getClass().getSimpleName());
        }
    }

    @Override
    public void sessionsRevoked(UUID userId) {
        realtime.disconnect(userId);
    }

    @Override
    public void loginRejectedWhileLocked() {
        meters.counter("iam_login_total", "result", "failure").increment();
    }

    @Override
    public void sessionStoreError() {
        meters.counter("iam_session_store_error_total").increment();
    }

    /** Thu hồi mọi phiên thì đóng luôn kết nối realtime (realtime §4 mục 3). */
    private void closeSockets(SecurityEvent event) {
        switch (event.type()) {
            case PASSWORD_CHANGED, PASSWORD_CHANGE_REVOKE_FAILED, REFRESH_REUSE_DETECTED ->
                    realtime.disconnect(event.userId());
            default -> {
                // Không liên quan phiên.
            }
        }
    }

    private static AuditWriter.Event row(SecurityEvent e) {
        return new AuditWriter.Event(
                e.type().name(),
                e.type().result(),
                e.userId(),
                null,
                null,
                e.detail(),
                e.phoneMasked());
    }

    private void count(SecurityEvent e) {
        switch (e.type()) {
            case REGISTER -> meters.counter("iam_register_total").increment();
            case LOGIN_SUCCESS ->
                    meters.counter("iam_login_total", "result", "success").increment();
            case LOGIN_FAILED -> meters.counter("iam_login_total", "result", "failure").increment();
            case ACCOUNT_LOCKED -> meters.counter("iam_lockout_total").increment();
            case REFRESH_REUSE_DETECTED -> meters.counter("iam_refresh_reuse_total").increment();
            case PASSWORD_CHANGED ->
                    meters.counter("iam_password_change_total", "result", "success").increment();
            case PASSWORD_CHANGE_REVOKE_FAILED ->
                    meters.counter("iam_password_change_total", "result", "revoke_failed")
                            .increment();
            case ACCESS_DENIED -> meters.counter("iam_access_denied_total").increment();
            case TOKEN_INVALID ->
                    meters.counter(
                                    "iam_token_invalid_total",
                                    "reason",
                                    e.detail().substring("reason=".length()))
                            .increment();
            case ADMIN_SEEDED -> {
                // DD §9.2: không có metric
            }
        }
    }

    private static void logEvent(SecurityEvent e) {
        var line = "SUCCESS".equals(e.type().result()) ? log.atInfo() : log.atWarn();
        line.log("Security event: type={} userId={}", e.type(), e.userId());
    }
}
