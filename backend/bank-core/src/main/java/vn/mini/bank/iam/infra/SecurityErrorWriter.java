package vn.mini.bank.iam.infra;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.iam.domain.IamErrorCode;

/**
 * Ghi {@link ErrorResponse} từ tầng filter (nơi {@code @RestControllerAdvice} không với tới): 401,
 * 403, 413. Thông báo cố định, không lộ lý do token sai.
 */
@Component
public class SecurityErrorWriter {

    private final JsonMapper json;

    SecurityErrorWriter(JsonMapper json) {
        this.json = json;
    }

    public void write(
            HttpServletResponse res,
            int status,
            IamErrorCode code,
            String message,
            String wwwAuthenticate)
            throws IOException {
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        if (wwwAuthenticate != null) {
            res.setHeader(HttpHeaders.WWW_AUTHENTICATE, wwwAuthenticate);
        }
        res.getWriter().write(json.writeValueAsString(ErrorResponse.of(code.name(), message)));
    }
}
