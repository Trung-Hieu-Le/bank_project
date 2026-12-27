package vn.mini.bank.common.signature;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Phía nhận của API có chữ ký (DD interbank §2): kiểm chữ ký request (sai thì 401, không gọi tiếp)
 * và ký response. Dùng cho đối tác (simulator), gateway và {@code /internal/**} của bank-core.
 */
public class SignedExchangeFilter extends OncePerRequestFilter {

    private static final int MAX_BODY_BYTES = 4096;

    private final HmacSigner signer;
    private final HmacVerifier verifier;
    private final Clock clock;

    public SignedExchangeFilter(String key, Clock clock) {
        this.signer = new HmacSigner(key);
        this.verifier = new HmacVerifier(signer, clock);
        this.clock = clock;
    }

    /** Gọi khi chữ ký đúng, trước khi đi tiếp. */
    protected void onVerified(HttpServletRequest request) {}

    /** Gọi khi chữ ký sai, thiếu hoặc quá hạn; request vẫn bị trả 401. */
    protected void onRejected(HttpServletRequest request) {}

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            response.setStatus(413);
            return;
        }
        String path =
                request.getQueryString() == null
                        ? request.getRequestURI()
                        : request.getRequestURI() + "?" + request.getQueryString();
        if (!verifier.verifyRequest(
                request.getMethod(),
                path,
                request.getHeader(HmacSigner.TIMESTAMP_HEADER),
                request.getHeader(HmacSigner.SIGNATURE_HEADER),
                body)) {
            logger.warn("security_event=SIGNATURE_INVALID method=" + request.getMethod());
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            onRejected(request);
            return;
        }
        onVerified(request);

        var buffered = new ContentCachingResponseWrapper(response);
        chain.doFilter(new CachedBodyRequest(request, body), buffered);
        long now = clock.instant().getEpochSecond();
        response.setHeader(HmacSigner.TIMESTAMP_HEADER, Long.toString(now));
        response.setHeader(
                HmacSigner.SIGNATURE_HEADER,
                signer.signResponse(
                        buffered.getStatus(), path, now, buffered.getContentAsByteArray()));
        buffered.copyBodyToResponse();
    }

    /** Cho phép đọc lại thân đã đọc để kiểm chữ ký. */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            var source = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return source.read();
                }

                @Override
                public int read(byte[] target, int off, int len) {
                    return source.read(target, off, len);
                }

                @Override
                public boolean isFinished() {
                    return source.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(
                    new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
