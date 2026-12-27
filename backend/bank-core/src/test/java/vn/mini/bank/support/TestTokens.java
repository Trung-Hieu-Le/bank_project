package vn.mini.bank.support;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Token giả tự ký bằng khóa ngẫu nhiên của lần chạy test, để đi qua filter chain thật. */
public final class TestTokens extends AbstractContainerTest {

    private TestTokens() {}

    public static String bearer(UUID sub, String role) {
        Instant now = Instant.now();
        Map<String, Object> c = new HashMap<>();
        c.put("iss", "bank-core-test");
        c.put("aud", List.of("bank-clients-test"));
        c.put("sub", sub.toString());
        c.put("role", role);
        c.put("jti", UUID.randomUUID().toString());
        c.put("iat", now);
        c.put("exp", now.plus(Duration.ofMinutes(15)));
        var set = JwtClaimsSet.builder().claims(m -> m.putAll(c)).build();
        var key = new SecretKeySpec(Base64.getDecoder().decode(TEST_SIGNING_KEY), "HmacSHA256");
        return "Bearer "
                + new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key))
                        .encode(
                                JwtEncoderParameters.from(
                                        JwsHeader.with(MacAlgorithm.HS256).build(), set))
                        .getTokenValue();
    }
}
