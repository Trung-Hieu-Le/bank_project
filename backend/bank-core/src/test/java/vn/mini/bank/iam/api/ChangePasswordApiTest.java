package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;
import static vn.mini.bank.iam.api.LoginTestSupport.login;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * P10: đổi mật khẩu qua tầng web + PostgreSQL + Redis thật (TC-60, 61, 107, 108, 109). Danh tính
 * giả lập bằng {@code Principal} (xác thực thật ở P11). Dữ liệu là giả. Vùng nhạy cảm (auth).
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class ChangePasswordApiTest extends AbstractContainerTest {

    static final String NEW_PASSWORD = "Newpass99";

    @Autowired AuthService auth;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired IamExceptionHandler handler;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = LoginTestSupport.mvc(auth, handler);
    }

    private record User(String phone, UUID id) {}

    private User registered() {
        String phone = freshPhone();
        auth.register(new RegisterCommand(phone, PASSWORD, null));
        UUID id =
                jdbc.sql("SELECT id FROM app_user WHERE phone = :p")
                        .param("p", "+84" + phone.substring(1))
                        .query(UUID.class)
                        .single();
        return new User(phone, id);
    }

    private MvcResult change(User u, String oldPw, String newPw) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.post("/auth/change-password")
                                .principal(new TestingAuthenticationToken(u.id().toString(), null))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"oldPassword\":\""
                                                + oldPw
                                                + "\",\"newPassword\":\""
                                                + newPw
                                                + "\"}"))
                .andReturn();
    }

    private String refreshTokenOf(User u) throws Exception {
        JsonNode b =
                json.readTree(login(mvc, u.phone(), PASSWORD).getResponse().getContentAsString());
        return b.get("refreshToken").asString();
    }

    private int refreshStatus(String token) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.post("/auth/refresh")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"refreshToken\":\"" + token + "\"}"))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private String code(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString()).get("code").asString();
    }

    // ---- TC-61 ----

    @Test
    void successChangesPasswordAndRevokesEveryRefreshToken() throws Exception {
        User u = registered();
        String s1 = refreshTokenOf(u);
        String s2 = refreshTokenOf(u);

        MvcResult r = change(u, PASSWORD, NEW_PASSWORD);

        assertThat(r.getResponse().getStatus()).isEqualTo(204);
        assertThat(refreshStatus(s1)).isEqualTo(401);
        assertThat(refreshStatus(s2)).isEqualTo(401);
        assertThat(login(mvc, u.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(401);
        assertThat(login(mvc, u.phone(), NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void storedHashIsBcryptAndNeverThePlainPassword() throws Exception {
        User u = registered();
        change(u, PASSWORD, NEW_PASSWORD);

        String hash =
                jdbc.sql("SELECT password_hash FROM app_user WHERE id = :id")
                        .param("id", u.id())
                        .query(String.class)
                        .single();

        assertThat(hash).startsWith("$2").hasSize(60).doesNotContain(NEW_PASSWORD);
    }

    @Test
    void otherUsersSessionsSurvive() throws Exception {
        User u = registered();
        User other = registered();
        String otherToken = refreshTokenOf(other);

        change(u, PASSWORD, NEW_PASSWORD);

        assertThat(refreshStatus(otherToken)).isEqualTo(200);
    }

    // ---- TC-60 ----

    @Test
    void wrongOldPasswordIs400AndCountsTowardsTheSameLockAsLogin() throws Exception {
        User u = registered();

        for (int i = 1; i <= 4; i++) {
            MvcResult r = change(u, "Wrong1234", NEW_PASSWORD);
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            assertThat(code(r)).isEqualTo("INVALID_OLD_PASSWORD");
        }
        // Lần thứ 5 (tính chung với login) → khóa.
        MvcResult fifth = login(mvc, u.phone(), "Wrong1234");
        assertThat(fifth.getResponse().getStatus()).isEqualTo(423);
    }

    @Test
    void passwordIsNotChangedWhenOldPasswordIsWrong() throws Exception {
        User u = registered();
        change(u, "Wrong1234", NEW_PASSWORD);

        assertThat(login(mvc, u.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    // ---- TC-108 ----

    @Test
    void fifthWrongOldPasswordLocksInsteadOfAnswering400() throws Exception {
        User u = registered();
        for (int i = 1; i <= 4; i++) {
            change(u, "Wrong1234", NEW_PASSWORD);
        }

        MvcResult r = change(u, "Wrong1234", NEW_PASSWORD);

        assertThat(r.getResponse().getStatus()).isEqualTo(423);
        assertThat(code(r)).isEqualTo("ACCOUNT_LOCKED");
        assertThat(r.getResponse().getHeader("Retry-After")).isNotBlank();
    }

    // ---- TC-107 ----

    @Test
    void lockedAccountCannotChangePasswordEvenWithTheRightOldPassword() throws Exception {
        User u = registered();
        for (int i = 1; i <= 5; i++) {
            login(mvc, u.phone(), "Wrong1234");
        }

        MvcResult r = change(u, PASSWORD, NEW_PASSWORD);

        assertThat(r.getResponse().getStatus()).isEqualTo(423);
        assertThat(login(mvc, u.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(423);
    }

    // ---- TC-109 ----

    @Test
    void weakNewPasswordIs400BeforeTheCounterIsTouched() throws Exception {
        User u = registered();

        for (int i = 0; i < 10; i++) {
            MvcResult r = change(u, "Wrong1234", "short");
            assertThat(r.getResponse().getStatus()).isEqualTo(400);
            assertThat(code(r)).isEqualTo("VALIDATION_ERROR");
        }
        // Bộ đếm chưa đổi: lần đăng nhập sai kế tiếp vẫn là 401, không phải 423.
        assertThat(login(mvc, u.phone(), "Wrong1234").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void oldPasswordOver72BytesIsRejectedBeforeBcrypt() throws Exception {
        User u = registered();

        MvcResult r = change(u, "a".repeat(73), NEW_PASSWORD);

        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(code(r)).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void successClearsTheFailureCounter() throws Exception {
        User u = registered();
        for (int i = 1; i <= 3; i++) {
            change(u, "Wrong1234", NEW_PASSWORD);
        }
        change(u, PASSWORD, NEW_PASSWORD); // đúng → xóa bộ đếm

        for (int i = 1; i <= 4; i++) {
            assertThat(login(mvc, u.phone(), "Wrong1234").getResponse().getStatus()).isEqualTo(401);
        }
    }

    // ---- TC-115 (DISABLED) ----

    @Test
    void disabledOrUnknownUserIs401() throws Exception {
        User u = registered();
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE id = :id")
                .param("id", u.id())
                .update();

        MvcResult r = change(u, PASSWORD, NEW_PASSWORD);

        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(code(r)).isEqualTo("UNAUTHENTICATED");
        assertThat(
                        change(new User(u.phone(), UUID.randomUUID()), PASSWORD, NEW_PASSWORD)
                                .getResponse()
                                .getStatus())
                .isEqualTo(401);
    }
}
