package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** TC-78, TC-126: giới hạn kích thước body, kể cả body chunked (không có Content-Length). */
class BodySizeLimitFilterTest {

    private static final int MAX = 100;

    private final BodySizeLimitFilter filter =
            new BodySizeLimitFilter(MAX, new SecurityErrorWriter(JsonMapper.builder().build()));

    private static MockHttpServletRequest post(byte[] body) {
        // setContent tự đặt Content-Length; ép về "không khai báo" để mô phỏng body chunked thật.
        var req =
                new MockHttpServletRequest("POST", "/auth/login") {
                    @Override
                    public long getContentLengthLong() {
                        return -1;
                    }

                    @Override
                    public int getContentLength() {
                        return -1;
                    }
                };
        req.setContent(body);
        return req;
    }

    private record Result(MockHttpServletResponse res, boolean reached, String bodySeen) {}

    private Result run(MockHttpServletRequest req) throws Exception {
        var res = new MockHttpServletResponse();
        var seen = new AtomicReference<String>();
        var chain =
                new MockFilterChain(
                        new jakarta.servlet.http.HttpServlet() {
                            @Override
                            protected void service(
                                    HttpServletRequest r,
                                    jakarta.servlet.http.HttpServletResponse s)
                                    throws IOException {
                                seen.set(
                                        new String(
                                                r.getInputStream().readAllBytes(),
                                                StandardCharsets.UTF_8));
                            }
                        });
        filter.doFilter(req, res, chain);
        return new Result(res, seen.get() != null, seen.get());
    }

    @Test
    void declaredContentLengthOverLimitIs413WithoutReadingTheBody() throws Exception {
        var req = new MockHttpServletRequest("POST", "/auth/login");
        req.setContent("x".repeat(MAX + 1).getBytes(StandardCharsets.UTF_8));
        req.addHeader("Content-Length", String.valueOf(MAX + 1));

        Result r = run(req);

        assertThat(r.res().getStatus()).isEqualTo(413);
        assertThat(r.res().getContentAsString()).contains("PAYLOAD_TOO_LARGE");
        assertThat(r.reached()).isFalse();
        // Không đọc body: toàn bộ byte vẫn còn nguyên trong luồng.
        assertThat(req.getInputStream().available()).isEqualTo(MAX + 1);
    }

    @Test
    void chunkedBodyOverLimitIs413AndNeverReachesTheChain() throws Exception {
        Result r = run(post("x".repeat(MAX * 50).getBytes(StandardCharsets.UTF_8)));

        assertThat(r.res().getStatus()).isEqualTo(413);
        assertThat(r.res().getContentType()).startsWith("application/json");
        assertThat(r.reached()).isFalse();
    }

    @Test
    void chunkedBodyExactlyAtLimitPassesAndIsReplayedIntact() throws Exception {
        String body = "y".repeat(MAX);

        Result r = run(post(body.getBytes(StandardCharsets.UTF_8)));

        assertThat(r.res().getStatus()).isEqualTo(200);
        assertThat(r.bodySeen()).isEqualTo(body);
    }

    @Test
    void oneByteOverTheLimitIsRejected() throws Exception {
        Result r = run(post("z".repeat(MAX + 1).getBytes(StandardCharsets.UTF_8)));

        assertThat(r.res().getStatus()).isEqualTo(413);
    }

    @Test
    void multiByteCharactersAreCountedInBytesNotCharacters() throws Exception {
        // 51 ký tự "é" = 102 byte UTF-8 > 100, dù chỉ 51 ký tự.
        Result r = run(post("é".repeat(51).getBytes(StandardCharsets.UTF_8)));

        assertThat(r.res().getStatus()).isEqualTo(413);
    }

    @Test
    void getRequestsAreNotTouched() throws Exception {
        var req = new MockHttpServletRequest("GET", "/me");

        Result r = run(req);

        assertThat(r.res().getStatus()).isEqualTo(200);
        assertThat(r.reached()).isTrue();
    }

    @Test
    void emptyPostPasses() throws Exception {
        Result r = run(post(new byte[0]));

        assertThat(r.res().getStatus()).isEqualTo(200);
        assertThat(r.bodySeen()).isEmpty();
    }
}
