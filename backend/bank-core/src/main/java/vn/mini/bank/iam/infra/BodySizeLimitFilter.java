package vn.mini.bank.iam.infra;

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
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;
import vn.mini.bank.iam.domain.IamErrorCode;

/**
 * Giới hạn kích thước body (DD §9.1, NFR-06): chặn trước bcrypt/JSON parser. {@code Content-Length}
 * quá lớn bị từ chối ngay, không đọc body. Body chunked (không có {@code Content-Length}) hoặc khai
 * sai chỉ bị đọc tối đa {@code max + 1} byte; vượt thì 413 và phần còn lại không được đọc. Body hợp
 * lệ được phát lại cho phần sau của chuỗi filter.
 */
public final class BodySizeLimitFilter extends OncePerRequestFilter {

    private static final Set<String> WITH_BODY = Set.of("POST", "PUT", "PATCH");

    private final int max;
    private final SecurityErrorWriter errors;

    public BodySizeLimitFilter(int max, SecurityErrorWriter errors) {
        if (max < 1) {
            throw new IllegalArgumentException("MAX_REQUEST_BODY_BYTES must be positive");
        }
        this.max = max;
        this.errors = errors;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (!WITH_BODY.contains(req.getMethod())) {
            chain.doFilter(req, res);
            return;
        }
        if (req.getContentLengthLong() > max) {
            reject(res);
            return;
        }
        byte[] body = req.getInputStream().readNBytes(max + 1);
        if (body.length > max) {
            reject(res);
            return;
        }
        chain.doFilter(new CachedBodyRequest(req, body), res);
    }

    private void reject(HttpServletResponse res) throws IOException {
        errors.write(res, 413, IamErrorCode.PAYLOAD_TOO_LARGE, "Nội dung yêu cầu quá lớn", null);
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("async read not supported");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String enc = getCharacterEncoding();
            Charset cs = enc == null ? StandardCharsets.UTF_8 : Charset.forName(enc);
            return new BufferedReader(new InputStreamReader(getInputStream(), cs));
        }
    }
}
