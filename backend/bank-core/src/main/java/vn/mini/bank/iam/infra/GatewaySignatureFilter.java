package vn.mini.bank.iam.infra;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.signature.SignedExchangeFilter;

/** Chữ ký đúng thì người gọi là gateway. Không đăng ký thành bean để chỉ chạy trong chuỗi riêng. */
class GatewaySignatureFilter extends SignedExchangeFilter {

    private static final Logger log = LoggerFactory.getLogger(GatewaySignatureFilter.class);
    private static final String EVENT = "INTERBANK_SIGNATURE_INVALID";

    private final AuditWriter audit;
    // Ai cũng gọi được mà không cần xác thực: tối đa một dòng audit mỗi phút cho mỗi instance.
    private final EventThrottle rejected;

    private final MeterRegistry metrics;

    GatewaySignatureFilter(String key, Clock clock, AuditWriter audit, MeterRegistry metrics) {
        super(key, clock);
        this.metrics = metrics;
        this.audit = audit;
        this.rejected = new EventThrottle(clock, Duration.ofMinutes(1));
    }

    /** Không ghi chữ ký, đường dẫn hay thân request (do người gọi tự chọn). */
    @Override
    protected void onRejected(HttpServletRequest request) {
        metrics.counter("interbank_security_total", "type", "SIGNATURE_INVALID").increment();
        if (!rejected.tryAcquire(EVENT)) {
            return;
        }
        try {
            audit.recordIndependent(
                    AuditWriter.Event.interbank(
                            EVENT, "DENIED", null, null, request.getRemoteAddr(), "INTERNAL_API"));
        } catch (RuntimeException e) {
            log.error(
                    "Security audit write failed: type={} error={}",
                    EVENT,
                    e.getClass().getSimpleName());
        }
    }

    @Override
    protected void onVerified(HttpServletRequest request) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        "interbank-gateway",
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_GATEWAY"))));
        SecurityContextHolder.setContext(context);
    }
}
