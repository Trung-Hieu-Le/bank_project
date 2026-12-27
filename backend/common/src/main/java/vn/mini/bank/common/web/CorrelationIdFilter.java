package vn.mini.bank.common.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * Gắn correlation-id cho mỗi request (CLAUDE.md, quy tắc 8): dùng giá trị client gửi nếu hợp lệ,
 * ngược lại sinh UUID. Đưa vào MDC (khóa {@link #MDC_KEY}) và header phản hồi; luôn dọn MDC sau
 * request.
 *
 * <p>Giá trị từ client chỉ nhận khi khớp {@code [A-Za-z0-9._-]{1,64}} để không chèn ký tự điều
 * khiển hay xuống dòng vào log (log injection).
 */
public class CorrelationIdFilter implements Filter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String incoming =
                request instanceof HttpServletRequest http ? http.getHeader(HEADER) : null;
        String id = incoming != null && VALID.matcher(incoming).matches() ? incoming : newId();
        MDC.put(MDC_KEY, id);
        if (response instanceof HttpServletResponse http) {
            http.setHeader(HEADER, id);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    /** correlation-id của request hiện tại; chuỗi mới nếu gọi ngoài request. */
    public static String current() {
        String id = MDC.get(MDC_KEY);
        return id != null ? id : newId();
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }
}
