package vn.mini.bank.common;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.common.web.CorrelationIdFilter;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    private String runAndCaptureMdc(MockHttpServletRequest req, MockHttpServletResponse res)
            throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        FilterChain chain = (r, s) -> seen.set(MDC.get(CorrelationIdFilter.MDC_KEY));
        filter.doFilter(req, res, chain);
        return seen.get();
    }

    @Test
    void usesValidIncomingIdAndEchoesIt() throws Exception {
        var req = new MockHttpServletRequest();
        req.addHeader(CorrelationIdFilter.HEADER, "abc-123_X.y");
        var res = new MockHttpServletResponse();

        assertThat(runAndCaptureMdc(req, res)).isEqualTo("abc-123_X.y");
        assertThat(res.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("abc-123_X.y");
    }

    @Test
    void generatesIdWhenMissing() throws Exception {
        var res = new MockHttpServletResponse();
        String seen = runAndCaptureMdc(new MockHttpServletRequest(), res);
        assertThat(seen).isNotBlank();
        assertThat(res.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(seen);
    }

    @Test
    void replacesMaliciousIncomingId() throws Exception {
        var req = new MockHttpServletRequest();
        req.addHeader(CorrelationIdFilter.HEADER, "x y\nINJECTED");
        String seen = runAndCaptureMdc(req, new MockHttpServletResponse());
        assertThat(seen).doesNotContain("INJECTED").doesNotContain("\n");

        var tooLong = new MockHttpServletRequest();
        tooLong.addHeader(CorrelationIdFilter.HEADER, "a".repeat(65));
        assertThat(runAndCaptureMdc(tooLong, new MockHttpServletResponse())).hasSize(36);
    }

    @Test
    void clearsMdcAfterRequestEvenOnFailure() throws Exception {
        FilterChain boom =
                (r, s) -> {
                    throw new IllegalStateException("boom");
                };
        try {
            filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), boom);
        } catch (IllegalStateException expected) {
            // chỉ cần MDC được dọn
        }
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void errorResponseCarriesCurrentCorrelationId() throws Exception {
        var req = new MockHttpServletRequest();
        req.addHeader(CorrelationIdFilter.HEADER, "req-42");
        AtomicReference<ErrorResponse> out = new AtomicReference<>();
        filter.doFilter(
                req,
                new MockHttpServletResponse(),
                (r, s) -> out.set(ErrorResponse.locked("ACCOUNT_LOCKED", "msg", 900)));

        assertThat(out.get().correlationId()).isEqualTo("req-42");
        assertThat(out.get().code()).isEqualTo("ACCOUNT_LOCKED");
        assertThat(out.get().retryAfterSeconds()).isEqualTo(900);
        assertThat(out.get().details()).isEmpty();
    }
}
