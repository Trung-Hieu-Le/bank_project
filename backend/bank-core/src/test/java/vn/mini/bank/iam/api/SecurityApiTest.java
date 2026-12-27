package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * P11: qua {@code SecurityFilterChain} thật (TC-28, 71, 78, 101, 102, 120, 123). Token xấu do test
 * tự ký bằng khóa sinh ngẫu nhiên của test. Vùng nhạy cảm (auth, phân quyền, DoS). Dữ liệu giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SecurityApiTest extends AbstractContainerTest {

    private static final String ISS = "bank-core-test";
    private static final String AUD = "bank-clients-test";

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;

    // ---------- helpers ----------

    private Map<String, Object> claims(String role) {
        Instant now = Instant.now();
        Map<String, Object> c = new HashMap<>();
        c.put("iss", ISS);
        c.put("aud", List.of(AUD));
        c.put("sub", UUID.randomUUID().toString());
        c.put("role", role);
        c.put("jti", UUID.randomUUID().toString());
        c.put("iat", now);
        c.put("exp", now.plus(Duration.ofMinutes(15)));
        return c;
    }

    private String sign(Map<String, Object> claims, javax.crypto.SecretKey key) {
        var set = JwtClaimsSet.builder().claims(c -> c.putAll(claims)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key))
                .encode(JwtEncoderParameters.from(header, set))
                .getTokenValue();
    }

    private String token(Map<String, Object> claims) {
        return sign(
                claims,
                new SecretKeySpec(Base64.getDecoder().decode(TEST_SIGNING_KEY), "HmacSHA256"));
    }

    private MvcResult get(String path, String authorization) throws Exception {
        var b = MockMvcRequestBuilders.get(path);
        if (authorization != null) {
            b.header("Authorization", authorization);
        }
        return mvc.perform(b).andReturn();
    }

    private String code(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString()).get("code").asString();
    }

    private void assertUnauthenticated(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(code(r)).isEqualTo("UNAUTHENTICATED");
        assertThat(r.getResponse().getHeader("WWW-Authenticate")).startsWith("Bearer");
        String body = r.getResponse().getContentAsString();
        assertThat(body).doesNotContain("expired", "signature", "Jwt", "exception");
    }

    // ---------- TC-28: token xấu ----------

    @Test
    void missingAuthorizationHeaderIs401() throws Exception {
        assertUnauthenticated(get("/me", null));
    }

    @Test
    void nonBearerSchemeIs401() throws Exception {
        assertUnauthenticated(get("/me", "Basic dXNlcjpwYXNz"));
    }

    @Test
    void garbageTokenIs401() throws Exception {
        assertUnauthenticated(get("/me", "Bearer not-a-jwt"));
    }

    @Test
    void tokenSignedWithAnotherKeyIs401() throws Exception {
        byte[] other = new byte[48];
        new java.security.SecureRandom().nextBytes(other);
        String t = sign(claims("CUSTOMER"), new SecretKeySpec(other, "HmacSHA256"));

        assertUnauthenticated(get("/me", "Bearer " + t));
    }

    @Test
    void algNoneTokenIs401() throws Exception {
        var enc = Base64.getUrlEncoder().withoutPadding();
        String header = enc.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
        String payload =
                enc.encodeToString(
                        ("{\"iss\":\""
                                        + ISS
                                        + "\",\"aud\":[\""
                                        + AUD
                                        + "\"],\"sub\":\""
                                        + UUID.randomUUID()
                                        + "\",\"role\":\"ADMIN\",\"jti\":\"x\",\"exp\":"
                                        + Instant.now().plusSeconds(600).getEpochSecond()
                                        + "}")
                                .getBytes(StandardCharsets.UTF_8));

        assertUnauthenticated(get("/me", "Bearer " + header + "." + payload + "."));
    }

    @Test
    void expiredTokenIs401() throws Exception {
        var c = claims("CUSTOMER");
        c.put("iat", Instant.now().minus(Duration.ofHours(2)));
        c.put("exp", Instant.now().minus(Duration.ofHours(1)));

        assertUnauthenticated(get("/me", "Bearer " + token(c)));
    }

    @Test
    void tokenWithoutExpIs401() throws Exception {
        var c = claims("CUSTOMER");
        c.remove("exp");

        assertUnauthenticated(get("/me", "Bearer " + token(c)));
    }

    @Test
    void wrongIssuerOrAudienceIs401() throws Exception {
        var badIss = claims("CUSTOMER");
        badIss.put("iss", "someone-else");
        var badAud = claims("CUSTOMER");
        badAud.put("aud", List.of("other-clients"));

        assertUnauthenticated(get("/me", "Bearer " + token(badIss)));
        assertUnauthenticated(get("/me", "Bearer " + token(badAud)));
    }

    @Test
    void missingOrUnknownRoleOrNonUuidSubjectIs401() throws Exception {
        var noRole = claims("CUSTOMER");
        noRole.remove("role");
        var badRole = claims("ROOT");
        var badSub = claims("CUSTOMER");
        badSub.put("sub", "not-a-uuid");
        var noJti = claims("CUSTOMER");
        noJti.remove("jti");

        assertUnauthenticated(get("/me", "Bearer " + token(noRole)));
        assertUnauthenticated(get("/me", "Bearer " + token(badRole)));
        assertUnauthenticated(get("/me", "Bearer " + token(badSub)));
        assertUnauthenticated(get("/me", "Bearer " + token(noJti)));
    }

    // ---------- TC-71: phân quyền theo vai trò ----------

    @Test
    void customerCallingAdminEndpointIs403Json() throws Exception {
        MvcResult r = get("/test/admin", "Bearer " + token(claims("CUSTOMER")));

        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        assertThat(code(r)).isEqualTo("FORBIDDEN");
    }

    @Test
    void adminCallingAdminEndpointIs200() throws Exception {
        assertThat(get("/test/admin", "Bearer " + token(claims("ADMIN"))).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void anonymousCallingAdminEndpointIs401NotForbidden() throws Exception {
        assertUnauthenticated(get("/test/admin", null));
    }

    // ---------- TC-101, TC-102 ----------

    @Test
    void notFoundMethodNotAllowedAndUnsupportedMediaTypeUseErrorResponse() throws Exception {
        String bearer = "Bearer " + token(claims("CUSTOMER"));

        MvcResult nf = get("/khong-co-duong-dan-nay", bearer);
        assertThat(nf.getResponse().getStatus()).isEqualTo(404);
        assertThat(code(nf)).isEqualTo("NOT_FOUND");

        MvcResult na =
                mvc.perform(MockMvcRequestBuilders.post("/me").header("Authorization", bearer))
                        .andReturn();
        assertThat(na.getResponse().getStatus()).isEqualTo(405);
        assertThat(code(na)).isEqualTo("METHOD_NOT_ALLOWED");

        MvcResult um =
                mvc.perform(
                                MockMvcRequestBuilders.post("/auth/login")
                                        .contentType(MediaType.TEXT_PLAIN)
                                        .content("phone=1"))
                        .andReturn();
        assertThat(um.getResponse().getStatus()).isEqualTo(415);
        assertThat(code(um)).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void unexpectedErrorIs500WithoutLeakingInternals() throws Exception {
        MvcResult r = get("/test/boom", "Bearer " + token(claims("CUSTOMER")));

        assertThat(r.getResponse().getStatus()).isEqualTo(500);
        assertThat(code(r)).isEqualTo("INTERNAL_ERROR");
        String body = r.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain("secret-internal-detail", "jdbc:", "IllegalState", "at vn.");
        assertThat(json.readTree(body).get("correlationId").asString()).isNotBlank();
    }

    /** DD iam §9.2, NFR-06: log của request mang correlationId trùng với mã trả cho client. */
    @Test
    void errorLogCarriesTheResponseCorrelationId(CapturedOutput output) throws Exception {
        MvcResult r = get("/test/boom", "Bearer " + token(claims("CUSTOMER")));
        String id =
                json.readTree(r.getResponse().getContentAsString()).get("correlationId").asString();

        assertThat(output.getAll().lines().filter(l -> l.contains("Unexpected error")))
                .isNotEmpty()
                .allMatch(l -> l.contains(id));
    }

    // ---------- TC-120: actuator, swagger ----------

    @Test
    void onlyHealthIsPublic() throws Exception {
        MvcResult health = get("/actuator/health", null);
        assertThat(health.getResponse().getStatus()).isEqualTo(200);
        // Boot 4 thêm "groups" (tên nhóm probe); điều cần bảo đảm là không lộ components/details.
        var healthJson = json.readTree(health.getResponse().getContentAsString());
        assertThat(healthJson.get("status").asString()).isEqualTo("UP");
        assertThat(healthJson.has("components")).isFalse();
        assertThat(healthJson.has("details")).isFalse();

        for (String p :
                List.of(
                        "/actuator/env",
                        "/actuator/beans",
                        "/actuator/heapdump",
                        "/actuator/info",
                        "/actuator/metrics",
                        "/actuator/configprops",
                        "/swagger-ui/index.html",
                        "/v3/api-docs")) {
            assertThat(get(p, null).getResponse().getStatus()).as(p).isEqualTo(401);
            // Có token vẫn không truy cập được: endpoint không được phơi ra.
            assertThat(get(p, "Bearer " + token(claims("ADMIN"))).getResponse().getStatus())
                    .as(p + " with token")
                    .isEqualTo(404);
        }
    }

    // ---------- TC-78: body quá lớn qua toàn bộ chuỗi filter ----------

    @Test
    void oversizedBodyIs413BeforeAnythingElse() throws Exception {
        String big = "{\"phone\":\"" + "9".repeat(5000) + "\",\"password\":\"x\"}";

        MvcResult r =
                mvc.perform(
                                MockMvcRequestBuilders.post("/auth/login")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(big))
                        .andReturn();

        assertThat(r.getResponse().getStatus()).isEqualTo(413);
        assertThat(code(r)).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(
                        json.readTree(r.getResponse().getContentAsString())
                                .get("correlationId")
                                .asString())
                .isNotBlank();
    }

    // ---------- TC-123: e2e register → login → GET /me ----------

    private MvcResult postJson(String path, String body, String authorization) throws Exception {
        var b =
                MockMvcRequestBuilders.post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body);
        if (authorization != null) {
            b.header("Authorization", authorization);
        }
        return mvc.perform(b).andReturn();
    }

    private String loginAccessToken(String phone, String password) throws Exception {
        MvcResult r =
                postJson(
                        "/auth/login",
                        "{\"phone\":\"" + phone + "\",\"password\":\"" + password + "\"}",
                        null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return json.readTree(r.getResponse().getContentAsString()).get("accessToken").asString();
    }

    @Test
    void registerLoginThenMeReturnsTheSamePersonAndNoTokenIs401() throws Exception {
        String phone = freshPhone();
        MvcResult reg =
                postJson(
                        "/auth/register",
                        "{\"phone\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\"}",
                        null);
        assertThat(reg.getResponse().getStatus()).isEqualTo(201);
        String id = json.readTree(reg.getResponse().getContentAsString()).get("id").asString();

        MvcResult me = get("/me", "Bearer " + loginAccessToken(phone, PASSWORD));

        assertThat(me.getResponse().getStatus()).isEqualTo(200);
        JsonNode b = json.readTree(me.getResponse().getContentAsString());
        assertThat(b.get("id").asString()).isEqualTo(id);
        assertThat(b.get("role").asString()).isEqualTo("CUSTOMER");
        assertUnauthenticated(get("/me", null));
    }

    @Test
    void changePasswordNeedsAValidTokenAndWorksWithOne() throws Exception {
        String phone = freshPhone();
        postJson(
                "/auth/register",
                "{\"phone\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\"}",
                null);
        String body = "{\"oldPassword\":\"" + PASSWORD + "\",\"newPassword\":\"Newpass99\"}";

        assertThat(postJson("/auth/change-password", body, null).getResponse().getStatus())
                .isEqualTo(401);
        String bearer = "Bearer " + loginAccessToken(phone, PASSWORD);
        assertThat(postJson("/auth/change-password", body, bearer).getResponse().getStatus())
                .isEqualTo(204);
    }

    @Test
    void tokenOfADisabledUserIsRejectedByMe() throws Exception {
        String phone = freshPhone();
        postJson(
                "/auth/register",
                "{\"phone\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\"}",
                null);
        String bearer = "Bearer " + loginAccessToken(phone, PASSWORD);
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE phone = :p")
                .param("p", "+84" + phone.substring(1))
                .update();

        assertUnauthenticated(get("/me", bearer));
    }

    @Test
    void publicAuthEndpointsNeedNoToken() throws Exception {
        // Sai định dạng refresh/logout vẫn đến được controller (401/204), không bị filter chặn.
        assertThat(
                        postJson("/auth/refresh", "{\"refreshToken\":\"x\"}", null)
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        assertThat(
                        postJson("/auth/logout", "{\"refreshToken\":\"x\"}", null)
                                .getResponse()
                                .getStatus())
                .isEqualTo(204);
        // Nhưng GET trên đường công khai không được miễn xác thực.
        assertThat(get("/auth/login", null).getResponse().getStatus()).isEqualTo(401);
    }
}
