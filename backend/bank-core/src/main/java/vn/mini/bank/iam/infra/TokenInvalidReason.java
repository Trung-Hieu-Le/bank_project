package vn.mini.bank.iam.infra;

import java.util.Optional;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;

/**
 * Phân loại lý do token bị từ chối (DD iam §9.2). Rỗng khi request không mang token. Chỉ trả nhãn
 * cố định, không bao giờ trả nội dung token hay thông điệp lỗi.
 */
final class TokenInvalidReason {

    private TokenInvalidReason() {}

    static Optional<String> of(AuthenticationException ex) {
        if (!(ex instanceof OAuth2AuthenticationException)) {
            return Optional.empty();
        }
        Throwable cause = ex.getCause();
        if (cause instanceof JwtValidationException invalid) {
            boolean expired =
                    invalid.getErrors().stream()
                            .anyMatch(e -> String.valueOf(e.getDescription()).contains("expired"));
            return Optional.of(expired ? "expired" : "claim");
        }
        if (cause instanceof BadJwtException bad) {
            String message = String.valueOf(bad.getMessage());
            if (message.contains("Invalid signature")) {
                return Optional.of("signature");
            }
            if (message.contains("algorithm")) {
                return Optional.of("alg");
            }
        }
        return Optional.of("malformed");
    }
}
