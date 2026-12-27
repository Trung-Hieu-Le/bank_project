package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import vn.mini.bank.audit.AuditWriter;

/** R10: chữ ký sai được ghi audit, nhưng người không xác thực không làm phình được bảng. */
class GatewaySignatureFilterTest {

    private static final String KEY = "test-only-key-0123456789-abcdefghij";

    private final AuditWriter audit = mock(AuditWriter.class);
    private final Clock clock = mock(Clock.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    private int send(GatewaySignatureFilter filter) throws Exception {
        var request = new MockHttpServletRequest("POST", "/internal/interbank/inbound");
        request.addHeader("X-Timestamp", "1");
        request.addHeader("X-Signature", "secret-looking-signature");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void floodWritesOneRowPerMinute() throws Exception {
        Instant start = Instant.parse("2026-12-25T00:00:00Z");
        when(clock.instant()).thenReturn(start);
        var filter = new GatewaySignatureFilter(KEY, clock, audit, metrics);

        for (int i = 0; i < 100; i++) {
            assertThat(send(filter)).isEqualTo(401);
        }
        var event = ArgumentCaptor.forClass(AuditWriter.Event.class);
        verify(audit).recordIndependent(event.capture());
        assertThat(event.getValue().eventType()).isEqualTo("INTERBANK_SIGNATURE_INVALID");
        assertThat(event.getValue().detail()).isEqualTo("INTERNAL_API");
        assertThat(event.getValue().toString()).doesNotContain("secret-looking-signature", KEY);

        // Metric đếm mọi lần bị từ chối, không bị tiết chế như audit.
        assertThat(metrics.counter("interbank_security_total", "type", "SIGNATURE_INVALID").count())
                .isEqualTo(100);

        when(clock.instant()).thenReturn(start.plusSeconds(61));
        send(filter);
        verify(audit, times(2)).recordIndependent(any());
    }

    @Test
    void auditFailureStillAnswers401() throws Exception {
        when(clock.instant()).thenReturn(Instant.now());
        doThrow(new IllegalStateException("db down")).when(audit).recordIndependent(any());

        assertThat(send(new GatewaySignatureFilter(KEY, clock, audit, metrics))).isEqualTo(401);
    }
}
