package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;
import static vn.mini.bank.iam.api.LoginTestSupport.login;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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
 * Review IAM-M5: TC-103 (revokeAll lỗi sau khi đổi hash), TC-74 (refresh, logout, đổi mật khẩu khi
 * kho phiên lỗi), TC-73 (input độc hại), TC-77 (quét log/response). Qua filter chain thật; lỗi kho
 * phiên giả lập bằng spy. Audit của TC-103 thuộc phần audit iam, chưa kiểm ở đây. Dữ liệu giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@AutoConfigureMockMvc
class IamFailClosedApiTest extends AbstractContainerTest {

    static final String NEW_PASSWORD = "Newpass99";

    private static final String UUID_PATTERN =
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @MockitoSpyBean SessionStore sessions;

    private record Session(String phone, String access, String refresh) {}

    @AfterEach
    void tearDown() {
        reset(sessions);
    }

    private static SessionStoreUnavailableException down() {
        return new SessionStoreUnavailableException("down", new RuntimeException("down"));
    }

    private MvcResult post(String path, String body, String bearer) throws Exception {
        var b =
                MockMvcRequestBuilders.post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body);
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        return mvc.perform(b).andReturn();
    }

    private MvcResult register(String phone, String password, String name) throws Exception {
        return post(
                "/auth/register",
                json.writeValueAsString(
                        Map.of("phone", phone, "password", password, "displayName", name)),
                null);
    }

    private Session signedIn() throws Exception {
        String phone = freshPhone();
        assertThat(register(phone, PASSWORD, "Ten Gia").getResponse().getStatus()).isEqualTo(201);
        var b = json.readTree(login(mvc, phone, PASSWORD).getResponse().getContentAsString());
        return new Session(
                phone, b.get("accessToken").asString(), b.get("refreshToken").asString());
    }

    private static String refreshBody(String token) {
        return "{\"refreshToken\":\"" + token + "\"}";
    }

    private MvcResult changePassword(Session s) throws Exception {
        return post(
                "/auth/change-password",
                "{\"oldPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}",
                s.access());
    }

    private static void assertUnavailable(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        assertThat(r.getResponse().getContentAsString())
                .contains("SERVICE_UNAVAILABLE")
                .doesNotContain("accessToken", "refreshToken", "Exception");
    }

    // ---- TC-103 ----

    @Test
    void revokeAllFailureAfterTheHashChangedIs503AndTheNewPasswordStaysValid() throws Exception {
        Session s = signedIn();
        doThrow(down()).when(sessions).revokeAll(any());

        assertUnavailable(changePassword(s));

        reset(sessions);
        assertThat(login(mvc, s.phone(), NEW_PASSWORD).getResponse().getStatus()).isEqualTo(200);
        assertThat(login(mvc, s.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(401);
    }

    // ---- TC-74 ----

    @Test
    void refreshWhileTheStoreIsDownIs503WithoutTokens() throws Exception {
        Session s = signedIn();
        doThrow(down()).when(sessions).rotate(anyString(), anyString(), any());

        assertUnavailable(post("/auth/refresh", refreshBody(s.refresh()), null));
    }

    @Test
    void logoutWhileTheStoreIsDownIs503() throws Exception {
        Session s = signedIn();
        doThrow(down()).when(sessions).revoke(anyString());

        assertUnavailable(post("/auth/logout", refreshBody(s.refresh()), null));
    }

    @Test
    void changePasswordWhileTheStoreIsDownIs503AndKeepsTheOldPassword() throws Exception {
        Session s = signedIn();
        doThrow(down()).when(sessions).acquireAttempt(anyString(), anyInt(), any(), any());

        assertUnavailable(changePassword(s));

        reset(sessions);
        assertThat(login(mvc, s.phone(), PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    // ---- TC-73 ----

    @Test
    void injectionInThePhoneIsRejectedAndNothingIsStored() throws Exception {
        long before = users();
        for (String phone :
                List.of(
                        "0900000001' OR '1'='1",
                        "0900000001; DROP TABLE app_user;--",
                        "<script>alert(1)</script>",
                        "0900000001\u0000",
                        "0900000001\r\nINFO forged")) {
            assertThat(register(phone, PASSWORD, "Ten").getResponse().getStatus()).isEqualTo(400);
        }
        assertThat(users()).isEqualTo(before);
    }

    @Test
    void controlCharactersInTheNameAreRejectedAndMarkupIsStoredAsPlainText() throws Exception {
        for (String name : List.of("a\nforged", "a\u0000b", "a\u001b[31mred")) {
            assertThat(register(freshPhone(), PASSWORD, name).getResponse().getStatus())
                    .isEqualTo(400);
        }
        String name = "<img src=x onerror=alert(1)>'; DROP TABLE app_user;--";
        MvcResult r = register(freshPhone(), PASSWORD, name);
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        assertThat(r.getResponse().getContentType()).startsWith("application/json");
        assertThat(
                        jdbc.sql("SELECT count(*) FROM app_user WHERE display_name = :n")
                                .param("n", name)
                                .query(Long.class)
                                .single())
                .isEqualTo(1);
    }

    private long users() {
        return jdbc.sql("SELECT count(*) FROM app_user").query(Long.class).single();
    }

    // ---- TC-77 ----

    @Test
    void logsAndErrorResponsesCarryNoPasswordTokenPhoneOrLongNumber() throws Exception {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        root.addAppender(appender);
        List<String> secrets = new ArrayList<>(List.of(PASSWORD, NEW_PASSWORD, "Wrong1234"));
        List<String> lines = new ArrayList<>();
        try {
            Session s = signedIn();
            secrets.addAll(List.of(s.access(), s.refresh(), s.phone(), s.phone().substring(1)));
            lines.add(errorBody(login(mvc, s.phone(), "Wrong1234")));
            lines.add(errorBody(register(s.phone(), PASSWORD, "Ten")));
            lines.add(errorBody(post("/auth/refresh", refreshBody(s.refresh() + "x"), null)));
            assertThat(changePassword(s).getResponse().getStatus()).isEqualTo(204);
            lines.add(errorBody(post("/auth/refresh", refreshBody(s.refresh()), null)));
            doThrow(down()).when(sessions).revoke(anyString());
            lines.add(errorBody(post("/auth/logout", refreshBody(s.refresh()), null)));
        } finally {
            root.detachAppender(appender);
        }
        for (ILoggingEvent e : List.copyOf(appender.list)) {
            lines.add(
                    e.getFormattedMessage()
                            + (e.getThrowableProxy() == null
                                    ? ""
                                    : e.getThrowableProxy().getMessage()));
        }
        for (String line : lines) {
            assertThat(line).doesNotContain(secrets);
            assertThat(line.replaceAll(UUID_PATTERN, "")).doesNotContainPattern("\\d{12,19}");
        }
    }

    private static String errorBody(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        return r.getResponse().getContentAsString();
    }
}
