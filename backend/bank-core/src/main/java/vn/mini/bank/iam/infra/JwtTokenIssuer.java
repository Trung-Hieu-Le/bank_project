package vn.mini.bank.iam.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Cấp access token JWT HS256 (ADR-0004, DD iam 2/9.1). Header luôn ép HS256. */
public class JwtTokenIssuer implements vn.mini.bank.iam.application.TokenIssuer {

    private final JwtEncoder encoder;
    private final Clock clock;
    private final String issuer;
    private final String audience;
    private final Duration ttl;

    public JwtTokenIssuer(
            SecretKey key, Clock clock, String issuer, String audience, Duration ttl) {
        this.encoder = NimbusJwtEncoder.withSecretKey(key).build();
        this.clock = clock;
        this.issuer = issuer;
        this.audience = audience;
        this.ttl = ttl;
    }

    @Override
    public String issue(UUID userId, vn.mini.bank.iam.domain.Role role) {
        return issue(userId, role.name());
    }

    /** Trả chuỗi JWT cho người dùng {@code userId} với vai trò {@code role}. */
    public String issue(UUID userId, String role) {
        Instant now = clock.instant();
        JwtClaimsSet claims =
                JwtClaimsSet.builder()
                        .issuer(issuer)
                        .audience(List.of(audience))
                        .subject(userId.toString())
                        .issuedAt(now)
                        .expiresAt(now.plus(ttl))
                        .id(UUID.randomUUID().toString())
                        .claim("role", role)
                        .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
