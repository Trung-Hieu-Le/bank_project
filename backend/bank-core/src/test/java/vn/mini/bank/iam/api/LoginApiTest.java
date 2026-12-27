package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;
import static vn.mini.bank.iam.api.LoginTestSupport.login;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.iam.domain.RotateResult;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.iam.domain.Sha256;
import vn.mini.bank.iam.infra.JwtValidation;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * P8: đăng nhập qua tầng web + PostgreSQL và Redis thật (TC-40, 42, 43, 47, 113, 115). Chưa đi qua
 * {@code SecurityFilterChain} (P11). Số điện thoại và mật khẩu là dữ liệu giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@ExtendWith(OutputCaptureExtension.class)
class LoginApiTest extends AbstractContainerTest {

    @Autowired AuthService auth;
    @Autowired SessionStore sessions;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired IamExceptionHandler handler;
    @Autowired StringRedisTemplate redis;
    @Autowired RedisConnectionFactory redisFactory;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = LoginTestSupport.mvc(auth, handler);
    }

    private String registered() {
        String phone = freshPhone();
        auth.register(new RegisterCommand(phone, PASSWORD, null));
        return phone;
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    // ---- TC-40, TC-113: đăng nhập đúng ----

    @Test
    void successReturnsBearerTokensWithConfiguredLifetimes() throws Exception {
        String phone = registered();
        MvcResult r = login(mvc, phone, PASSWORD);

        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(r.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode b = body(r);
        assertThat(b.get("tokenType").asString()).isEqualTo("Bearer");
        assertThat(b.get("expiresIn").asLong()).isEqualTo(900);
        assertThat(b.get("refreshExpiresIn").asLong()).isEqualTo(1209600);
        assertThat(b.get("refreshToken").asString()).matches("^[A-Za-z0-9_-]{43}$");
    }

    @Test
    void accessTokenIsAValidJwtForTheUserWithExpiryMatchingExpiresIn() throws Exception {
        String phone = registered();
        UUID userId =
                jdbc.sql("SELECT id FROM app_user WHERE phone = :p")
                        .param("p", "+84" + phone.substring(1))
                        .query(UUID.class)
                        .single();
        JsonNode b = body(login(mvc, phone, PASSWORD));

        var key =
                new javax.crypto.spec.SecretKeySpec(
                        java.util.Base64.getDecoder().decode(TEST_SIGNING_KEY), "HmacSHA256");
        Jwt jwt =
                JwtValidation.decoder(key, "bank-core-test", "bank-clients-test")
                        .decode(b.get("accessToken").asString());

        assertThat(jwt.getSubject()).isEqualTo(userId.toString());
        assertThat(jwt.<String>getClaim("role")).isEqualTo("CUSTOMER");
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt()).toSeconds())
                .isEqualTo(900);
        assertThat(jwt.getClaimAsString("phone")).isNull(); // không đưa PII vào token
    }

    @Test
    void refreshTokenIsUsableAndStoredOnlyAsHash() throws Exception {
        String phone = registered();
        String refresh = body(login(mvc, phone, PASSWORD)).get("refreshToken").asString();

        assertThat(redis.keys("iam:*")).noneMatch(k -> k.contains(refresh));
        assertThat(redis.hasKey("iam:rt:" + Sha256.hex(refresh))).isTrue();
        assertThat(
                        sessions.rotate(
                                Sha256.hex(refresh),
                                Sha256.hex("x" + refresh),
                                Duration.ofMinutes(1)))
                .isInstanceOf(RotateResult.Ok.class);
    }

    // ---- NFR-02: lỗi đồng nhất ----

    @Test
    void unknownPhoneAndWrongPasswordGiveIdenticalAnswers() throws Exception {
        String known = registered();
        MvcResult wrong = login(mvc, known, "Wrong1234");
        MvcResult unknown = login(mvc, freshPhone(), "Wrong1234");

        assertThat(wrong.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknown.getResponse().getStatus()).isEqualTo(401);
        JsonNode a = body(wrong);
        JsonNode u = body(unknown);
        assertThat(a.get("code").asString()).isEqualTo("INVALID_CREDENTIALS");
        assertThat(u.get("code").asString()).isEqualTo(a.get("code").asString());
        assertThat(u.get("message").asString()).isEqualTo(a.get("message").asString());
        assertThat(u.propertyNames()).containsExactlyInAnyOrderElementsOf(a.propertyNames());
    }

    // ---- TC-42, TC-43: khóa sau 5 lần sai ----

    @Test
    void fifthWrongAttemptLocksWithRetryAfter() throws Exception {
        String phone = registered();
        for (int i = 1; i <= 4; i++) {
            assertThat(login(mvc, phone, "Wrong1234").getResponse().getStatus())
                    .as("lần %d", i)
                    .isEqualTo(401);
        }
        MvcResult fifth = login(mvc, phone, "Wrong1234");

        assertThat(fifth.getResponse().getStatus()).isEqualTo(423);
        JsonNode b = body(fifth);
        assertThat(b.get("code").asString()).isEqualTo("ACCOUNT_LOCKED");
        long retry = b.get("retryAfterSeconds").asLong();
        assertThat(retry).isBetween(1L, 900L);
        assertThat(fifth.getResponse().getHeader("Retry-After")).isEqualTo(Long.toString(retry));
        assertThat(b.get("correlationId").asString()).isNotBlank(); // mọi lỗi có correlationId
    }

    @Test
    void correctPasswordWhileLockedIsStillRefusedAndDoesNotExtendTheLock() throws Exception {
        String phone = registered();
        for (int i = 0; i < 5; i++) {
            login(mvc, phone, "Wrong1234");
        }
        long first = body(login(mvc, phone, PASSWORD)).get("retryAfterSeconds").asLong();
        Thread.sleep(1_100);
        MvcResult again = login(mvc, phone, PASSWORD);

        assertThat(again.getResponse().getStatus()).isEqualTo(423);
        assertThat(body(again).get("retryAfterSeconds").asLong()).isLessThan(first);
    }

    @Test
    void correctPasswordOnTheFifthAttemptStillLogsIn() throws Exception {
        String phone = registered();
        for (int i = 0; i < 4; i++) {
            login(mvc, phone, "Wrong1234");
        }
        assertThat(login(mvc, phone, PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void successfulLoginResetsTheFailureCounter() throws Exception {
        String phone = registered();
        for (int i = 0; i < 3; i++) {
            login(mvc, phone, "Wrong1234");
        }
        assertThat(login(mvc, phone, PASSWORD).getResponse().getStatus()).isEqualTo(200);
        for (int i = 0; i < 4; i++) {
            assertThat(login(mvc, phone, "Wrong1234").getResponse().getStatus()).isEqualTo(401);
        }
    }

    // ---- TC-47: SĐT chưa đăng ký bị khóa y hệt ----

    @Test
    void unregisteredPhoneIsLockedExactlyLikeARegisteredOne() throws Exception {
        String phone = freshPhone();
        for (int i = 1; i <= 4; i++) {
            assertThat(login(mvc, phone, "Wrong1234").getResponse().getStatus()).isEqualTo(401);
        }
        MvcResult fifth = login(mvc, phone, "Wrong1234");
        assertThat(fifth.getResponse().getStatus()).isEqualTo(423);
        assertThat(body(fifth).get("code").asString()).isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void lockKeyIsPerNormalizedNumberNotPerSpelling() throws Exception {
        String phone = registered(); // 09xxxxxxxx
        String intl = "+84 " + phone.substring(1, 4) + " " + phone.substring(4);
        for (int i = 0; i < 3; i++) {
            login(mvc, phone, "Wrong1234");
        }
        login(mvc, intl, "Wrong1234");
        MvcResult fifth = login(mvc, "84" + phone.substring(1), "Wrong1234");
        assertThat(fifth.getResponse().getStatus()).isEqualTo(423);
    }

    // ---- TC-115: user DISABLED ----

    @Test
    void disabledUserCannotLoginEvenWithTheRightPassword() throws Exception {
        String phone = registered();
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE phone = :p")
                .param("p", "+84" + phone.substring(1))
                .update();

        MvcResult r = login(mvc, phone, PASSWORD);
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(body(r).get("code").asString()).isEqualTo("INVALID_CREDENTIALS");
    }

    // ---- Validation ở biên ----

    @Test
    void malformedPhoneIsAValidationErrorNotAnAttempt() throws Exception {
        MvcResult r = login(mvc, "abc", PASSWORD);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString())
                .contains("VALIDATION_ERROR", "PHONE_INVALID");
    }

    @Test
    void passwordOver72BytesIsRejectedBeforeBcrypt() throws Exception {
        MvcResult r = login(mvc, freshPhone(), "a1" + "b".repeat(71));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).contains("PASSWORD_TOO_LONG");
    }

    @Test
    void passwordStrengthIsNotCheckedOnLogin() throws Exception {
        MvcResult r = login(mvc, freshPhone(), "abc"); // yếu nhưng chỉ là sai thông tin
        assertThat(r.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void passwordAndTokensAreNeverLogged(CapturedOutput output) throws Exception {
        String phone = registered();
        String secret = "Zq" + UUID.randomUUID().toString().substring(0, 8) + "9";
        login(mvc, phone, secret); // sai
        String refresh = body(login(mvc, phone, PASSWORD)).get("refreshToken").asString();

        assertThat(output.getAll()).doesNotContain(secret, refresh, PASSWORD);
    }

    // ---- Cấu hình Redis được Spring Boot 4 đọc đúng tên thuộc tính ----

    @Test
    void redisTimeoutAndEndpointComeFromConfiguration() {
        var lettuce = (LettuceConnectionFactory) redisFactory;
        assertThat(lettuce.getClientConfiguration().getCommandTimeout())
                .isEqualTo(Duration.ofMillis(500));
        assertThat(lettuce.getPort()).isEqualTo(AbstractContainerTest.redisPort());
        assertThat(lettuce.getHostName()).isEqualTo(AbstractContainerTest.redisHost());
    }
}
