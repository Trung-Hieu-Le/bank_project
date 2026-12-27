package vn.mini.bank.transfer.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/**
 * T11b: qua {@code SecurityFilterChain} thật. Truy cập chéo chủ, phân quyền admin, input độc hại,
 * luồng OTP end-to-end (S01, S05, S10). Token do test tự ký bằng khóa ngẫu nhiên của test.
 */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "transfer.otp-expose=true"})
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureMockMvc
class TransferSecurityApiTest extends AbstractContainerTest {

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    TransferFixtures fx;
    UUID user;
    Acct src;
    Acct dst;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        src = fx.account(user, 50_000_000);
        dst = fx.account(fx.user(), 0);
    }

    String bearer(UUID sub, String role) {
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

    MvcResult post(String path, String auth, String key, String body) throws Exception {
        var b =
                MockMvcRequestBuilders.post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body);
        if (auth != null) {
            b.header("Authorization", auth);
        }
        if (key != null) {
            b.header("Idempotency-Key", key);
        }
        return mvc.perform(b).andReturn();
    }

    MvcResult get(String path, String auth) throws Exception {
        var b = MockMvcRequestBuilders.get(path);
        if (auth != null) {
            b.header("Authorization", auth);
        }
        return mvc.perform(b).andReturn();
    }

    JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    String create(Acct from, String number, String amount) {
        return "{\"sourceAccountId\":\""
                + from.id()
                + "\",\"destinationAccountNumber\":\""
                + number
                + "\",\"amount\":\""
                + amount
                + "\"}";
    }

    static String key() {
        return "key-" + UUID.randomUUID();
    }

    @Test
    void noTokenIs401OnEveryTransferEndpoint() throws Exception {
        UUID ref = UUID.randomUUID();
        assertThat(
                        post("/transfers", null, key(), create(src, dst.number(), "1000"))
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        assertThat(
                        post("/transfers/" + ref + "/confirm", null, null, "{\"otp\":\"123456\"}")
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
        assertThat(get("/transfers/" + ref, null).getResponse().getStatus()).isEqualTo(401);
        assertThat(get("/admin/transfers/" + ref, null).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void customerCannotCallAdminEndpointButAdminCanAndIsAudited() throws Exception {
        var made =
                post(
                        "/transfers",
                        bearer(user, "CUSTOMER"),
                        key(),
                        create(src, dst.number(), "1000"));
        UUID ref = UUID.fromString(body(made).get("transferRef").asString());
        assertThat(
                        get("/admin/transfers/" + ref, bearer(user, "CUSTOMER"))
                                .getResponse()
                                .getStatus())
                .isEqualTo(403);
        UUID admin = fx.user();
        var r = get("/admin/transfers/" + ref, bearer(admin, "ADMIN"));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(r.getResponse().getContentAsString()).doesNotContain(dst.number());
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND event_type ="
                                        + " 'TRANSFER_ADMIN_VIEW' AND user_id = ?",
                                ref,
                                admin))
                .isEqualTo(1);
        assertThat(
                        get("/admin/transfers/" + UUID.randomUUID(), bearer(admin, "ADMIN"))
                                .getResponse()
                                .getStatus())
                .isEqualTo(404);
    }

    @Test
    void crossOwnerAccessLooksIdenticalToNotFound() throws Exception {
        var made =
                post(
                        "/transfers",
                        bearer(user, "CUSTOMER"),
                        key(),
                        create(src, dst.number(), "1000"));
        UUID ref = UUID.fromString(body(made).get("transferRef").asString());
        String intruder = bearer(fx.user(), "CUSTOMER");

        var foreign = get("/transfers/" + ref, intruder);
        var missing = get("/transfers/" + UUID.randomUUID(), intruder);
        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(body(foreign).get("code").asString())
                .isEqualTo(body(missing).get("code").asString());
        assertThat(body(foreign).get("message").asString())
                .isEqualTo(body(missing).get("message").asString());

        assertThat(
                        get("/accounts/" + src.id() + "/transactions", intruder)
                                .getResponse()
                                .getStatus())
                .isEqualTo(404);
        var useForeignSource =
                post("/transfers", intruder, key(), create(src, dst.number(), "1000"));
        assertThat(useForeignSource.getResponse().getStatus()).isEqualTo(404);
        assertThat(body(useForeignSource).get("code").asString()).isEqualTo("ACCOUNT_NOT_FOUND");
        var confirmForeign =
                post("/transfers/" + ref + "/confirm", intruder, null, "{\"otp\":\"123456\"}");
        assertThat(confirmForeign.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void maliciousInputIsRejectedBeforeAnyOrder() throws Exception {
        String auth = bearer(user, "CUSTOMER");
        for (String amount :
                new String[] {"1e3", "-5", "0", "1000.5", "1' OR '1'='1", "9999999999999999"}) {
            var r = post("/transfers", auth, key(), create(src, dst.number(), amount));
            assertThat(r.getResponse().getStatus()).as(amount).isEqualTo(400);
        }
        var r = post("/transfers", auth, key(), create(src, "1' OR '1'='1", "1000"));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(
                        post("/transfers", auth, "short", create(src, dst.number(), "1000"))
                                .getResponse()
                                .getStatus())
                .isEqualTo(400);
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE initiator_user_id = ?", user))
                .isZero();
    }

    @Test
    void otpFlowEndToEndAndBadOtpFormatIs400() throws Exception {
        String auth = bearer(user, "CUSTOMER");
        var created = post("/transfers", auth, key(), create(src, dst.number(), "12000000"));
        assertThat(created.getResponse().getStatus()).isEqualTo(202);
        JsonNode b = body(created);
        assertThat(b.get("status").asString()).isEqualTo("PENDING_OTP");
        String ref = b.get("transferRef").asString();
        String otp = b.get("otp").asString();
        assertThat(created.getResponse().getContentAsString()).doesNotContain(dst.number());

        assertThat(
                        post("/transfers/" + ref + "/confirm", auth, null, "{\"otp\":\"12ab56\"}")
                                .getResponse()
                                .getStatus())
                .isEqualTo(400);
        var wrong = otp.equals("000000") ? "111111" : "000000";
        var bad = post("/transfers/" + ref + "/confirm", auth, null, "{\"otp\":\"" + wrong + "\"}");
        assertThat(bad.getResponse().getStatus()).isEqualTo(400);
        assertThat(body(bad).get("code").asString()).isEqualTo("OTP_INVALID");

        var ok = post("/transfers/" + ref + "/confirm", auth, null, "{\"otp\":\"" + otp + "\"}");
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(ok).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("12000000");
    }
}
