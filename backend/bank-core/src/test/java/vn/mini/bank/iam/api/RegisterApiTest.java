package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * P7: đăng ký qua tầng web (MockMvc dựng tay với validator và handler thật) + service + PostgreSQL
 * thật. Chưa đi qua {@code SecurityFilterChain} (đó là P11, TC-123). Dữ liệu là số/mật khẩu giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4") // nhanh cho test
@ExtendWith(OutputCaptureExtension.class)
class RegisterApiTest extends AbstractContainerTest {

    private static final String PASSWORD = "Abcdef12";
    private static final AtomicInteger SEQ = new AtomicInteger(1_000);

    @Autowired AuthService auth;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired IamExceptionHandler handler;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        var validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        mvc =
                MockMvcBuilders.standaloneSetup(new AuthController(auth))
                        .setControllerAdvice(handler)
                        .setValidator(validator)
                        .build();
    }

    /** SĐT giả duy nhất mỗi lần gọi: 09 + 8 số. */
    private static String freshPhone() {
        return "09" + String.format("%08d", 10_000_000 + SEQ.incrementAndGet());
    }

    private MvcResult register(String body) throws Exception {
        return mvc.perform(
                        post("/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andReturn();
    }

    private static String body(String phone, String password) {
        return "{\"phone\":\"" + phone + "\",\"password\":\"" + password + "\"}";
    }

    // ---- Đăng ký thành công ----

    @Test
    void registerReturns201WithProfileAndNoSecrets() throws Exception {
        String phone = freshPhone();
        String res =
                mvc.perform(
                                post("/auth/register")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"phone\":\""
                                                        + phone
                                                        + "\",\"password\":\""
                                                        + PASSWORD
                                                        + "\",\"displayName\":\"  Ten Gia  \"}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.id").isNotEmpty())
                        .andExpect(jsonPath("$.phone").value("+84" + phone.substring(1)))
                        .andExpect(jsonPath("$.displayName").value("Ten Gia"))
                        .andExpect(jsonPath("$.role").value("CUSTOMER"))
                        .andExpect(jsonPath("$.createdAt").isNotEmpty())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        assertThat(res).doesNotContain(PASSWORD).doesNotContainIgnoringCase("hash");
    }

    // ---- TC-30, TC-31: SĐT chuẩn hóa và trùng ----

    @Test
    void sameNumberInAnotherFormatIsRejectedAs409() throws Exception {
        String phone = freshPhone(); // 09xxxxxxxx
        assertThat(register(body(phone, PASSWORD)).getResponse().getStatus()).isEqualTo(201);

        String sameInternational = "+84 " + phone.substring(1, 4) + " " + phone.substring(4);
        MvcResult r = register(body(sameInternational, PASSWORD));

        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(r.getResponse().getContentAsString())
                .contains("PHONE_ALREADY_REGISTERED")
                .doesNotContain(phone);
        assertThat(count(phone)).isEqualTo(1);
    }

    @Test
    void duplicateRegistrationDoesNotLogThePhoneNumber(CapturedOutput output) throws Exception {
        String phone = freshPhone();
        assertThat(register(body(phone, PASSWORD)).getResponse().getStatus()).isEqualTo(201);
        assertThat(register(body(phone, PASSWORD)).getResponse().getStatus()).isEqualTo(409);
        // NFR-06: không SĐT đầy đủ trong log, kể cả log tự động của Hibernate/driver.
        assertThat(output.getAll()).doesNotContain(phone.substring(1));
    }

    @Test
    void parallelRegistrationsOfOneNumberCreateExactlyOneUser() throws Exception {
        String phone = freshPhone();
        int n = 10;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch ready = new CountDownLatch(n);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Boolean>> results =
                    java.util.stream.IntStream.range(0, n)
                            .mapToObj(i ->
                                    pool.submit(() -> {
                                        ready.countDown();
                                        go.await();
                                        try {
                                            auth.register(
                                                    new RegisterCommand(phone, PASSWORD, null));
                                            return true;
                                        } catch (IamException e) {
                                            assertThat(e.code())
                                                    .isEqualTo(
                                                            IamErrorCode.PHONE_ALREADY_REGISTERED);
                                            return false;
                                        }
                                    }))
                            .toList();
            ready.await();
            go.countDown();
            long created = 0;
            for (var f : results) {
                if (f.get()) {
                    created++;
                }
            }
            assertThat(created).isEqualTo(1);
            assertThat(count(phone)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- TC-32: validation ----

    @Test
    void weakPasswordsAreRejectedWithRuleCodesAndNeverEchoed() throws Exception {
        String phone = freshPhone();
        String weak = "abc"; // quá ngắn và thiếu số
        MvcResult r = register(body(phone, weak));

        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        String res = r.getResponse().getContentAsString();
        assertThat(res)
                .contains(
                        "VALIDATION_ERROR", "PASSWORD_TOO_SHORT", "PASSWORD_NEEDS_LETTER_AND_DIGIT")
                .doesNotContain("\"abc\"");
        assertThat(count(phone)).isZero();
    }

    @Test
    void seventyThreeBytePasswordIsRejected() throws Exception {
        String phone = freshPhone();
        MvcResult r = register(body(phone, "a1" + "b".repeat(71)));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).contains("PASSWORD_TOO_LONG");
    }

    @Test
    void missingAndInvalidFieldsAreAllReportedTogether() throws Exception {
        MvcResult r = register("{\"phone\":\"0100000001\"}");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        String res = r.getResponse().getContentAsString();
        assertThat(res).contains("PHONE_INVALID", "REQUIRED", "\"field\":\"password\"");
    }

    @Test
    void phoneInjectionPayloadIsRejectedAndNothingIsStored() throws Exception {
        long before = jdbc.sql("SELECT count(*) FROM app_user").query(Long.class).single();
        MvcResult r = register(body("0900000001'; DROP TABLE app_user;--", PASSWORD));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(jdbc.sql("SELECT count(*) FROM app_user").query(Long.class).single())
                .isEqualTo(before);
    }

    // ---- TC-125: họ tên ----

    @Test
    void displayNameOf101CharactersIsRejected() throws Exception {
        MvcResult r =
                register(
                        "{\"phone\":\""
                                + freshPhone()
                                + "\",\"password\":\""
                                + PASSWORD
                                + "\",\"displayName\":\""
                                + "a".repeat(101)
                                + "\"}");
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).contains("DISPLAY_NAME_TOO_LONG");
    }

    @Test
    void blankDisplayNameIsStoredAsNull() throws Exception {
        String phone = freshPhone();
        MvcResult r =
                register(
                        "{\"phone\":\""
                                + phone
                                + "\",\"password\":\""
                                + PASSWORD
                                + "\",\"displayName\":\"   \"}");
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        assertThat(
                        jdbc.sql(
                                        "SELECT count(*) FROM app_user WHERE phone = :p AND display_name IS NULL")
                                .param("p", "+84" + phone.substring(1))
                                .query(Long.class)
                                .single())
                .isEqualTo(1);
    }

    // ---- TC-33: bcrypt, không lộ mật khẩu ----

    @Test
    void passwordIsStoredAsBcryptAndNeverLogged(CapturedOutput output) throws Exception {
        String phone = freshPhone();
        String secret = "Zq" + UUID.randomUUID().toString().substring(0, 8) + "9";
        assertThat(register(body(phone, secret)).getResponse().getStatus()).isEqualTo(201);

        String hash =
                jdbc.sql("SELECT password_hash FROM app_user WHERE phone = :p")
                        .param("p", "+84" + phone.substring(1))
                        .query(String.class)
                        .single();
        assertThat(hash).hasSize(60).matches("^\\$2[aby]\\$\\d{2}\\$.{53}$").doesNotContain(secret);
        assertThat(output.getAll()).doesNotContain(secret);
    }

    // ---- TC-34: không tự nâng quyền ----

    @Test
    void roleInBodyIsIgnored() throws Exception {
        String phone = freshPhone();
        mvc.perform(
                        post("/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"phone\":\""
                                                + phone
                                                + "\",\"password\":\""
                                                + PASSWORD
                                                + "\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
        String role =
                jdbc.sql("SELECT role FROM app_user WHERE phone = :p")
                        .param("p", "+84" + phone.substring(1))
                        .query(String.class)
                        .single();
        assertThat(role).isEqualTo("CUSTOMER");
    }

    // ---- TC-100: JSON hỏng ----

    @Test
    void malformedBodiesAreAnswered400MalformedRequest() throws Exception {
        for (String bad :
                List.of(
                        "{not json",
                        "",
                        "[]",
                        "{\"phone\":{\"a\":1},\"password\":\"x\"}",
                        "null")) {
            MvcResult r = register(bad);
            assertThat(r.getResponse().getStatus()).as("body: %s", bad).isEqualTo(400);
            assertThat(r.getResponse().getContentAsString())
                    .as("body: %s", bad)
                    .contains("MALFORMED_REQUEST")
                    .doesNotContain("Exception", "jackson", "at vn.mini");
        }
    }

    @Test
    void frameworkErrorsUseTheCommonErrorModel() throws Exception {
        mvc.perform(get("/auth/register"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(post("/auth/register").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    // ---- TC-17: cam kết JSON ----

    @Test
    void errorJsonOmitsEmptyDetailsAndNullRetryAfter() throws Exception {
        String plain = json.writeValueAsString(ErrorResponse.of("X", "m"));
        assertThat(plain).doesNotContain("details").doesNotContain("retryAfterSeconds");

        String locked = json.writeValueAsString(ErrorResponse.locked("ACCOUNT_LOCKED", "m", 900));
        assertThat(locked).contains("\"retryAfterSeconds\":900").doesNotContain("details");
    }

    private long count(String phoneInput) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE phone = :p")
                .param("p", "+84" + phoneInput.substring(1))
                .query(Long.class)
                .single();
    }
}
