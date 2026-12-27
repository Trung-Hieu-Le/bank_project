package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/** P5 (spike): ký/kiểm HS256 bằng Spring Security 7.1; từ chối mọi biến thể không hợp lệ. */
class JwtSpikeTest {

    private static final String ISS = "test-issuer";
    private static final String AUD = "test-audience";
    private static final UUID USER = UUID.randomUUID();

    private static SecretKey randomKey() {
        byte[] bytes =
                new byte[64]; // đủ dài để Nimbus cho phép ký thử HS384 ở test dùng chung khóa
        new SecureRandom().nextBytes(bytes);
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    private final SecretKey key = randomKey();
    private final JwtDecoder decoder = JwtValidation.decoder(key, ISS, AUD);

    private JwtTokenIssuer issuer(SecretKey k, Clock clock) {
        return new JwtTokenIssuer(k, clock, ISS, AUD, Duration.ofMinutes(15));
    }

    /** Token ký bằng Nimbus trực tiếp để tạo biến thể sai (alg khác, thiếu claim...). */
    private String craft(JWSAlgorithm alg, byte[] secret, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(alg), claims);
        jwt.sign(new MACSigner(secret));
        return jwt.serialize();
    }

    private JWTClaimsSet.Builder validClaims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(ISS)
                .audience(List.of(AUD))
                .subject(USER.toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(600)))
                .jwtID(UUID.randomUUID().toString())
                .claim("role", "CUSTOMER");
    }

    @Test
    void validTokenRoundTrips() {
        String token = issuer(key, Clock.systemUTC()).issue(USER, "ADMIN");
        Jwt jwt = decoder.decode(token);
        assertThat(jwt.getSubject()).isEqualTo(USER.toString());
        assertThat(jwt.<String>getClaim("role")).isEqualTo("ADMIN");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(ISS); // getIssuer() ép về URL, không dùng
        assertThat(jwt.getAudience()).containsExactly(AUD);
        assertThat(jwt.getHeaders().get("alg")).hasToString("HS256");
    }

    @Test
    void expiredTokenIsRejected() {
        Clock past = Clock.fixed(Instant.now().minus(Duration.ofHours(1)), ZoneOffset.UTC);
        String token = issuer(key, past).issue(USER, "CUSTOMER");
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void wrongSignatureIsRejected() {
        String token = issuer(randomKey(), Clock.systemUTC()).issue(USER, "CUSTOMER");
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tamperedPayloadIsRejected() {
        String token = issuer(key, Clock.systemUTC()).issue(USER, "CUSTOMER");
        String[] parts = token.split("\\.");
        String payload =
                new String(Base64.getUrlDecoder().decode(parts[1])).replace("CUSTOMER", "ADMIN");
        String forged =
                parts[0]
                        + "."
                        + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes())
                        + "."
                        + parts[2];
        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void algNoneIsRejected() throws Exception {
        String header =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString("{\"alg\":\"none\"}".getBytes());
        String payload =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(validClaims().build().toString().getBytes());
        assertThatThrownBy(() -> decoder.decode(header + "." + payload + "."))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void otherHmacAlgorithmIsRejectedEvenWithSameKey() throws Exception {
        String token = craft(JWSAlgorithm.HS384, key.getEncoded(), validClaims().build());
        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void missingOrWrongClaimsAreRejected() throws Exception {
        byte[] k = key.getEncoded();
        var wrongIss = validClaims().issuer("evil").build();
        var wrongAud = validClaims().audience(List.of("other")).build();
        var noRole = new JWTClaimsSet.Builder(validClaims().build()).claim("role", null).build();
        var badRole = validClaims().claim("role", "ROOT").build();
        var noSub = new JWTClaimsSet.Builder(validClaims().build()).subject(null).build();
        var badSub = validClaims().subject("not-a-uuid").build();
        var noExp = new JWTClaimsSet.Builder(validClaims().build()).expirationTime(null).build();
        var noJti = new JWTClaimsSet.Builder(validClaims().build()).jwtID(null).build();

        var cases = new java.util.LinkedHashMap<String, JWTClaimsSet>();
        cases.put("wrongIss", wrongIss);
        cases.put("wrongAud", wrongAud);
        cases.put("noRole", noRole);
        cases.put("badRole", badRole);
        cases.put("noSub", noSub);
        cases.put("badSub", badSub);
        cases.put("noExp", noExp);
        cases.put("noJti", noJti);
        cases.forEach((name, c) -> {
            try {
                String token = craft(JWSAlgorithm.HS256, k, c);
                assertThatThrownBy(() -> decoder.decode(token))
                        .as("case %s", name)
                        .isInstanceOf(JwtException.class);
            } catch (AssertionError e) {
                throw new AssertionError("case " + name + " was accepted", e);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        // đối chứng: bộ claim hợp lệ vẫn qua
        assertThat(decoder.decode(craft(JWSAlgorithm.HS256, k, validClaims().build()))).isNotNull();
    }

    @Test
    void garbageIsRejected() {
        assertThatThrownBy(() -> decoder.decode("not-a-jwt")).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> decoder.decode("")).isInstanceOf(JwtException.class);
    }
}
