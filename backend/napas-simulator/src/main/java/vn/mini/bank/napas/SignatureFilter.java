package vn.mini.bank.napas;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.mini.bank.common.signature.SignedExchangeFilter;

/**
 * Mặc định mọi đường đều phải ký; chỉ {@code /demo/**} và health được miễn. Dùng servlet path (đã
 * chuẩn hóa) để quyết định miễn.
 */
@Component
class SignatureFilter extends SignedExchangeFilter {

    SignatureFilter(@Value("${napas.hmac-key}") String key) {
        super(key, Clock.systemUTC());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return path.startsWith("/demo/") || path.equals("/actuator/health");
    }
}
