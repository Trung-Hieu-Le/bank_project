package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;
import static vn.mini.bank.iam.api.LoginTestSupport.login;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.iam.domain.SessionStoreUnavailableException;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * P12 (FR-14, NFR-06, DD iam §7, §9.2): audit và metric của sự kiện bảo mật. TC-76, 79, 103
 * (audit), 116..119. Qua filter chain thật, PostgreSQL và Redis thật. Dữ liệu giả.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "iam.admin-seed.phone=0900000777",
            "iam.admin-seed.password=Seedpass99" // guard:allow-secret (giá trị giả cho test)
        })
@AutoConfigureMockMvc
class IamAuditApiTest extends AbstractContainerTest {

    static final String NEW_PASSWORD = "Newpass99";

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired MeterRegistry meters;
    @MockitoSpyBean SessionStore sessions;

    private record Session(String phone, UUID userId, String access, String refresh) {}

    @AfterEach
    void tearDown() {
        reset(sessions);
        jdbc.sql("DROP TRIGGER IF EXISTS trg_test_audit_fail ON audit_log").update();
    }

    private MvcResult post(String path, String body, String bearer, String correlationId)
            throws Exception {
        var b =
                MockMvcRequestBuilders.post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body);
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        if (correlationId != null) {
            b.header("X-Correlation-Id", correlationId);
        }
        return mvc.perform(b).andReturn();
    }

    private MvcResult register(String phone, String correlationId) throws Exception {
        return post(
                "/auth/register",
                json.writeValueAsString(Map.of("phone", phone, "password", PASSWORD)),
                null,
                correlationId);
    }

    private Session signedIn() throws Exception {
        String phone = freshPhone();
        var created = register(phone, null);
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        UUID id =
                UUID.fromString(
                        json.readTree(created.getResponse().getContentAsString())
                                .get("id")
                                .asString());
        var b = json.readTree(login(mvc, phone, PASSWORD).getResponse().getContentAsString());
        return new Session(
                phone, id, b.get("accessToken").asString(), b.get("refreshToken").asString());
    }

    private static String refreshBody(String token) {
        return "{\"refreshToken\":\"" + token + "\"}";
    }

    private MvcResult changePassword(Session s) throws Exception {
        return post(
                "/auth/change-password",
                "{\"oldPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}",
                s.access(),
                null);
    }

    private static String masked(String phone) {
        return "+84*****" + phone.substring(phone.length() - 4);
    }

    private List<Map<String, Object>> rows(String type, UUID userId) {
        return jdbc.sql("SELECT * FROM audit_log WHERE event_type = :t AND user_id = :u")
                .param("t", type)
                .param("u", userId)
                .query()
                .listOfRows();
    }

    private long countSince(String type, String detail, Instant since) {
        return jdbc.sql(
                        "SELECT count(*) FROM audit_log WHERE event_type = :t AND detail = :d"
                                + " AND occurred_at >= :s")
                .param("t", type)
                .param("d", detail)
                .param("s", java.sql.Timestamp.from(since))
                .query(Long.class)
                .single();
    }

    private double metric(String name, String... tags) {
        Counter c = meters.find(name).tags(tags).counter();
        return c == null ? 0 : c.count();
    }

    // ---- TC-76, TC-79, TC-119 ----

    @Test
    void registerIsAuditedWithMaskedPhoneAndCorrelationId() throws Exception {
        String phone = freshPhone();
        double before = metric("iam_register_total");

        var r = register(phone, "corr-register-1");

        UUID id =
                UUID.fromString(
                        json.readTree(r.getResponse().getContentAsString()).get("id").asString());
        assertThat(rows("REGISTER", id))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("result")).isEqualTo("SUCCESS");
                    assertThat(row.get("phone_masked")).isEqualTo(masked(phone));
                    assertThat(row.get("correlation_id")).isEqualTo("corr-register-1");
                });
        assertThat(metric("iam_register_total") - before).isEqualTo(1);
    }

    @Test
    void loginSuccessAndFailureAreAudited() throws Exception {
        double ok = metric("iam_login_total", "result", "success");
        double bad = metric("iam_login_total", "result", "failure");
        Session s = signedIn();

        login(mvc, s.phone(), "Wrong1234");

        assertThat(rows("LOGIN_SUCCESS", s.userId())).hasSize(1);
        assertThat(rows("LOGIN_FAILED", s.userId()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("result")).isEqualTo("FAILURE");
                    assertThat(row.get("phone_masked")).isEqualTo(masked(s.phone()));
                });
        assertThat(metric("iam_login_total", "result", "success") - ok).isEqualTo(1);
        assertThat(metric("iam_login_total", "result", "failure") - bad).isEqualTo(1);
    }

    @Test
    void unknownPhoneFailureIsAuditedWithoutAUser() throws Exception {
        String phone = freshPhone();

        login(mvc, phone, PASSWORD);

        assertThat(
                        jdbc.sql(
                                        "SELECT count(*) FROM audit_log WHERE event_type ="
                                                + " 'LOGIN_FAILED' AND user_id IS NULL AND"
                                                + " phone_masked = :p")
                                .param("p", masked(phone))
                                .query(Long.class)
                                .single())
                .isPositive();
    }

    // ---- TC-117 ----

    @Test
    void lockoutIsRecordedOnceAndRejectionsWhileLockedOnlyCountAsMetric() throws Exception {
        Session s = signedIn();
        double lockouts = metric("iam_lockout_total");
        for (int i = 0; i < 5; i++) {
            login(mvc, s.phone(), "Wrong1234");
        }
        assertThat(rows("LOGIN_FAILED", s.userId())).hasSize(5);
        double failures = metric("iam_login_total", "result", "failure");

        assertThat(login(mvc, s.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(423);

        assertThat(rows("LOGIN_FAILED", s.userId())).hasSize(5);
        assertThat(
                        jdbc.sql(
                                        "SELECT count(*) FROM audit_log WHERE event_type ="
                                                + " 'ACCOUNT_LOCKED' AND phone_masked = :p AND"
                                                + " user_id = :u")
                                .param("p", masked(s.phone()))
                                .param("u", s.userId())
                                .query(Long.class)
                                .single())
                .isEqualTo(1);
        assertThat(metric("iam_lockout_total") - lockouts).isEqualTo(1);
        assertThat(metric("iam_login_total", "result", "failure") - failures).isEqualTo(1);
    }

    @Test
    void reusedRefreshTokenIsAudited() throws Exception {
        Session s = signedIn();
        double before = metric("iam_refresh_reuse_total");
        post("/auth/refresh", refreshBody(s.refresh()), null, null);

        post("/auth/refresh", refreshBody(s.refresh()), null, null);

        assertThat(rows("REFRESH_REUSE_DETECTED", s.userId())).hasSize(1);
        assertThat(metric("iam_refresh_reuse_total") - before).isEqualTo(1);
    }

    @Test
    void reusedRefreshTokenOnLogoutIsAudited() throws Exception {
        Session s = signedIn();
        post("/auth/refresh", refreshBody(s.refresh()), null, null);

        post("/auth/logout", refreshBody(s.refresh()), null, null);

        assertThat(rows("REFRESH_REUSE_DETECTED", s.userId())).hasSize(1);
    }

    @Test
    void passwordChangeIsAudited() throws Exception {
        Session s = signedIn();
        double before = metric("iam_password_change_total", "result", "success");

        assertThat(changePassword(s).getResponse().getStatus()).isEqualTo(204);

        assertThat(rows("PASSWORD_CHANGED", s.userId())).hasSize(1);
        assertThat(metric("iam_password_change_total", "result", "success") - before).isEqualTo(1);
    }

    // ---- TC-103 ----

    @Test
    void revokeAllFailureAfterTheHashChangedIsAudited() throws Exception {
        Session s = signedIn();
        double before = metric("iam_password_change_total", "result", "revoke_failed");
        double errors = metric("iam_session_store_error_total");
        doThrow(new SessionStoreUnavailableException("down", new RuntimeException("down")))
                .when(sessions)
                .revokeAll(any());

        assertThat(changePassword(s).getResponse().getStatus()).isEqualTo(503);

        assertThat(rows("PASSWORD_CHANGE_REVOKE_FAILED", s.userId()))
                .singleElement()
                .satisfies(row -> assertThat(row.get("result")).isEqualTo("FAILURE"));
        assertThat(metric("iam_password_change_total", "result", "revoke_failed") - before)
                .isEqualTo(1);
        assertThat(metric("iam_session_store_error_total") - errors).isEqualTo(1);
    }

    @Test
    void accessDeniedIsAuditedEveryTimeWithThePathButNoQuery() throws Exception {
        Session s = signedIn();
        double before = metric("iam_access_denied_total");
        String path = "/admin/transfers/" + UUID.randomUUID();

        for (int i = 0; i < 2; i++) {
            var r =
                    mvc.perform(
                                    MockMvcRequestBuilders.get(path + "?q=x")
                                            .header("Authorization", "Bearer " + s.access()))
                            .andReturn();
            assertThat(r.getResponse().getStatus()).isEqualTo(403);
        }

        assertThat(rows("ACCESS_DENIED", s.userId()))
                .hasSize(2)
                .allSatisfy(row -> {
                    assertThat(row.get("result")).isEqualTo("DENIED");
                    assertThat(row.get("detail")).isEqualTo(path);
                });
        assertThat(metric("iam_access_denied_total") - before).isEqualTo(2);
    }

    // ---- TC-116 ----

    @Test
    void invalidTokensAreCountedEveryTimeButAuditedOncePerMinutePerReason() throws Exception {
        Session s = signedIn();
        String[] parts = s.access().split("\\.");
        var url = Base64.getUrlEncoder().withoutPadding();
        String payload =
                new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        Map<String, String> tokens =
                Map.of(
                        "signature",
                        parts[0] + "." + parts[1] + "." + url.encodeToString(new byte[32]),
                        "expired",
                        sign(
                                parts[0],
                                payload.replaceFirst("\"exp\":\\d+", "\"exp\":1000000900")
                                        .replaceFirst("\"iat\":\\d+", "\"iat\":1000000000")),
                        "claim",
                        sign(parts[0], payload.replace("bank-clients-test", "someone-else")),
                        "alg",
                        url.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8))
                                + "."
                                + parts[1]
                                + ".",
                        "malformed",
                        "not-a-jwt");
        Instant since = Instant.now().minusSeconds(1);

        for (var e : tokens.entrySet()) {
            double before = metric("iam_token_invalid_total", "reason", e.getKey());
            for (int i = 0; i < 3; i++) {
                assertThat(me(e.getValue())).as(e.getKey()).isEqualTo(401);
            }
            assertThat(metric("iam_token_invalid_total", "reason", e.getKey()) - before)
                    .as("metric %s", e.getKey())
                    .isEqualTo(3);
            assertThat(countSince("TOKEN_INVALID", "reason=" + e.getKey(), since))
                    .as("audit %s", e.getKey())
                    .isEqualTo(1);
        }
    }

    @Test
    void missingTokenIsNotAnInvalidToken() throws Exception {
        long before = tokenRows();

        assertThat(mvc.perform(MockMvcRequestBuilders.get("/me")).andReturn())
                .satisfies(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));

        assertThat(tokenRows()).isEqualTo(before);
    }

    private long tokenRows() {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE event_type = 'TOKEN_INVALID'")
                .query(Long.class)
                .single();
    }

    private int me(String token) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.get("/me")
                                .header("Authorization", "Bearer " + token))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private static String sign(String header, String payload) throws Exception {
        var url = Base64.getUrlEncoder().withoutPadding();
        String body = header + "." + url.encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(TEST_SIGNING_KEY), "HmacSHA256"));
        return body
                + "."
                + url.encodeToString(mac.doFinal(body.getBytes(StandardCharsets.US_ASCII)));
    }

    // ---- ADMIN_SEEDED ----

    @Test
    void seededAdminIsAudited() {
        var rows =
                jdbc.sql(
                                "SELECT a.phone_masked, a.correlation_id FROM audit_log a JOIN"
                                        + " app_user u ON u.id = a.user_id WHERE a.event_type ="
                                        + " 'ADMIN_SEEDED' AND u.phone = '+84900000777'")
                        .query()
                        .listOfRows();
        assertThat(rows)
                .singleElement()
                .satisfies(r -> assertThat(r.get("phone_masked")).isEqualTo("+84*****0777"));
    }

    /** Ép INSERT vào audit_log lỗi (thật ở DB) cho các loại sự kiện đã cho. */
    private void breakAuditFor(String types) {
        jdbc.sql(
                        "CREATE OR REPLACE FUNCTION test_audit_fail() RETURNS trigger AS $$ BEGIN"
                                + " RAISE EXCEPTION 'audit down'; END; $$ LANGUAGE plpgsql")
                .update();
        jdbc.sql(
                        "CREATE TRIGGER trg_test_audit_fail BEFORE INSERT ON audit_log FOR EACH ROW"
                                + " WHEN (NEW.event_type IN ("
                                + types
                                + ")) EXECUTE FUNCTION test_audit_fail()")
                .update();
    }

    // ---- TC-118 ----

    @Test
    void auditFailureRollsBackRegister() throws Exception {
        String phone = freshPhone();
        breakAuditFor("'REGISTER'");

        assertThat(register(phone, null).getResponse().getStatus()).isEqualTo(500);

        assertThat(
                        jdbc.sql("SELECT count(*) FROM app_user WHERE phone = :p")
                                .param("p", "+84" + phone.substring(1))
                                .query(Long.class)
                                .single())
                .isZero();
    }

    @Test
    void auditFailureRollsBackPasswordChange() throws Exception {
        Session s = signedIn();
        breakAuditFor("'PASSWORD_CHANGED'");

        assertThat(changePassword(s).getResponse().getStatus()).isEqualTo(500);

        assertThat(login(mvc, s.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void independentAuditFailureDoesNotChangeTheBusinessResult() throws Exception {
        Session s = signedIn();
        breakAuditFor("'LOGIN_SUCCESS','LOGIN_FAILED'");

        assertThat(login(mvc, s.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(200);
        assertThat(login(mvc, s.phone(), "Wrong1234").getResponse().getStatus()).isEqualTo(401);
    }
}
