package vn.mini.bank.iam.infra;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import vn.mini.bank.common.security.JwtClockSkew;

/**
 * Dựng bộ giải mã JWT chỉ nhận HS256, kiểm hạn, iss, aud và claim bắt buộc (exp, jti, sub, role;
 * iat không kiểm được: decoder tự gán iat=now khi thiếu) (DD iam 9.1, NFR-04).
 */
public final class JwtValidation {

    private static final Set<String> ROLES = Set.of("CUSTOMER", "ADMIN");

    private JwtValidation() {}

    public static JwtDecoder decoder(SecretKey key, String issuer, String audience) {
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(validator(issuer, audience));
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> validator(String issuer, String audience) {
        return new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(JwtClockSkew.VALUE),
                new JwtIssuerValidator(issuer),
                required("exp"),
                required("jti"),
                new JwtClaimValidator<List<String>>(
                        "aud", aud -> aud != null && aud.contains(audience)),
                new JwtClaimValidator<String>("sub", JwtValidation::isUuid),
                new JwtClaimValidator<String>(
                        "role", role -> role != null && ROLES.contains(role)));
    }

    private static OAuth2TokenValidator<Jwt> required(String claim) {
        return new JwtClaimValidator<Object>(claim, Objects::nonNull);
    }

    private static boolean isUuid(String value) {
        if (value == null) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
