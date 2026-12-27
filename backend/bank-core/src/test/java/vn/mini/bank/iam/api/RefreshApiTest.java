package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;
import static vn.mini.bank.iam.api.LoginTestSupport.login;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.iam.domain.RefreshTokens;
import vn.mini.bank.iam.domain.RotateResult;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.iam.domain.Sha256;
import vn.mini.bank.realtime.Realtime;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * P9: refresh và logout qua tầng web + PostgreSQL + Redis thật (TC-50..53, 105, 106, 115 phần
 * refresh, 124). Chưa qua {@code SecurityFilterChain} (P11). Dữ liệu là giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class RefreshApiTest extends AbstractContainerTest {

    @Autowired AuthService auth;
    @Autowired SessionStore sessions;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired IamExceptionHandler handler;

    @MockitoSpyBean Realtime realtime;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = LoginTestSupport.mvc(auth, handler);
    }

    private record Session(String phone, String refreshToken, String accessToken) {}

    private Session loggedIn() throws Exception {
        String phone = freshPhone();
        auth.register(new RegisterCommand(phone, PASSWORD, null));
        return loginAgain(phone);
    }

    private Session loginAgain(String phone) throws Exception {
        JsonNode b = json.readTree(login(mvc, phone, PASSWORD).getResponse().getContentAsString());
        return new Session(
                phone, b.get("refreshToken").asString(), b.get("accessToken").asString());
    }

    private MvcResult post(String path, String body) throws Exception {
        return mvc.perform(
                        MockMvcRequestBuilders.post(path)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andReturn();
    }

    private MvcResult refresh(String token) throws Exception {
        return post("/auth/refresh", "{\"refreshToken\":\"" + token + "\"}");
    }

    private MvcResult logout(String token, boolean all) throws Exception {
        return post(
                "/auth/logout", "{\"refreshToken\":\"" + token + "\",\"allSessions\":" + all + "}");
    }

    private int status(MvcResult r) {
        return r.getResponse().getStatus();
    }

    private String code(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString()).get("code").asString();
    }

    // ---- TC-50 ----

    @Test
    void refreshRotatesAndReturnsNewTokens() throws Exception {
        Session s = loggedIn();
        MvcResult r = refresh(s.refreshToken());

        assertThat(status(r)).isEqualTo(200);
        assertThat(r.getResponse().getHeader("Cache-Control")).contains("no-store");
        JsonNode b = json.readTree(r.getResponse().getContentAsString());
        assertThat(b.get("refreshToken").asString())
                .matches("^[A-Za-z0-9_-]{43}$")
                .isNotEqualTo(s.refreshToken());
        assertThat(b.get("accessToken").asString()).isNotBlank();
        assertThat(b.get("expiresIn").asLong()).isEqualTo(900);
        // Token mới dùng được, token cũ không còn dùng được (đã ROTATED).
        assertThat(status(refresh(b.get("refreshToken").asString()))).isEqualTo(200);
    }

    // ---- TC-51 ----

    @Test
    void reusingRotatedTokenRevokesEverySessionOfTheUser() throws Exception {
        Session s = loggedIn();
        Session second = loginAgain(s.phone());
        String fresh =
                json.readTree(refresh(s.refreshToken()).getResponse().getContentAsString())
                        .get("refreshToken")
                        .asString();

        MvcResult reuse = refresh(s.refreshToken());

        assertThat(status(reuse)).isEqualTo(401);
        assertThat(code(reuse)).isEqualTo("INVALID_REFRESH_TOKEN");
        assertThat(status(refresh(fresh))).isEqualTo(401);
        assertThat(status(refresh(second.refreshToken()))).isEqualTo(401);
    }

    // ---- TC-52 ----

    @Test
    void twoParallelRefreshesOnlyOneWins() throws Exception {
        Session s = loggedIn();
        var pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            Future<Integer> f1 =
                    pool.submit(() -> {
                        go.await();
                        return status(refresh(s.refreshToken()));
                    });
            Future<Integer> f2 =
                    pool.submit(() -> {
                        go.await();
                        return status(refresh(s.refreshToken()));
                    });
            go.countDown();
            assertThat(java.util.List.of(f1.get(), f2.get())).containsExactlyInAnyOrder(200, 401);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- TC-124 ----

    @Test
    void malformedOrUnknownRefreshTokenIs401WithSameCode() throws Exception {
        for (String bad :
                new String[] {
                    "", "short", "a".repeat(42), "a".repeat(44), "!".repeat(43), "a".repeat(43)
                }) {
            MvcResult r = refresh(bad);
            assertThat(status(r)).as(bad).isEqualTo(401);
            assertThat(code(r)).isEqualTo("INVALID_REFRESH_TOKEN");
        }
        assertThat(status(post("/auth/refresh", "{}"))).isEqualTo(401);
        assertThat(status(post("/auth/refresh", "{\"refreshToken\":null}"))).isEqualTo(401);
        // Số được Jackson ép thành chuỗi "12345": sai định dạng V-RT nên là 401 (DD API-03).
        assertThat(status(post("/auth/refresh", "{\"refreshToken\":12345}"))).isEqualTo(401);
        // Object lồng nhau không ép được thành chuỗi: JSON sai kiểu nên là 400.
        assertThat(status(post("/auth/refresh", "{\"refreshToken\":{\"a\":1}}"))).isEqualTo(400);
        assertThat(status(post("/auth/refresh", "{broken"))).isEqualTo(400);
    }

    @Test
    void logoutWithMalformedOrUnknownTokenIs204() throws Exception {
        assertThat(status(logout("short", false))).isEqualTo(204);
        assertThat(status(logout("a".repeat(43), true))).isEqualTo(204);
        assertThat(status(post("/auth/logout", "{}"))).isEqualTo(204);
        assertThat(status(post("/auth/logout", "{broken"))).isEqualTo(400);
    }

    // ---- TC-53 ----

    @Test
    void logoutInvalidatesThatTokenOnly() throws Exception {
        Session s = loggedIn();
        Session other = loginAgain(s.phone());

        assertThat(status(logout(s.refreshToken(), false))).isEqualTo(204);

        assertThat(status(refresh(s.refreshToken()))).isEqualTo(401);
        assertThat(status(refresh(other.refreshToken()))).isEqualTo(200);
    }

    // ---- TC-105 ----

    @Test
    void logoutAllSessionsRevokesEveryRefreshOfTheUser() throws Exception {
        Session s = loggedIn();
        Session other = loginAgain(s.phone());
        Session stranger = loggedIn();

        assertThat(status(logout(s.refreshToken(), true))).isEqualTo(204);

        assertThat(status(refresh(s.refreshToken()))).isEqualTo(401);
        assertThat(status(refresh(other.refreshToken()))).isEqualTo(401);
        assertThat(status(refresh(stranger.refreshToken()))).isEqualTo(200);
    }

    // ---- TC-106 ----

    @Test
    void rotatedTokenSentToLogoutIsTreatedAsReuse() throws Exception {
        Session s = loggedIn();
        Session other = loginAgain(s.phone());
        refresh(s.refreshToken());

        assertThat(status(logout(s.refreshToken(), false))).isEqualTo(204);

        assertThat(status(refresh(other.refreshToken()))).isEqualTo(401);
    }

    // ---- TC-115 (phần refresh) ----

    @Test
    void disabledUserRefreshRevokesSessionsAndIs401() throws Exception {
        Session s = loggedIn();
        Session other = loginAgain(s.phone());
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE phone = :p")
                .param("p", "+84" + s.phone().substring(1))
                .update();

        MvcResult r = refresh(s.refreshToken());

        assertThat(status(r)).isEqualTo(401);
        assertThat(code(r)).isEqualTo("INVALID_REFRESH_TOKEN");
        // revokeAll đã chạy: phiên còn lại cũng mất, kể cả khi user được bật lại.
        jdbc.sql("UPDATE app_user SET status = 'ACTIVE' WHERE phone = :p")
                .param("p", "+84" + s.phone().substring(1))
                .update();
        assertThat(status(refresh(other.refreshToken()))).isEqualTo(401);
    }

    @Test
    void refreshReadsRoleFromDatabaseNotFromTheOldToken() throws Exception {
        Session s = loggedIn();
        jdbc.sql("UPDATE app_user SET role = 'ADMIN' WHERE phone = :p")
                .param("p", "+84" + s.phone().substring(1))
                .update();

        JsonNode b = json.readTree(refresh(s.refreshToken()).getResponse().getContentAsString());
        String payload = b.get("accessToken").asString().split("\\.")[1];
        String claims = new String(java.util.Base64.getUrlDecoder().decode(payload));

        assertThat(claims).contains("\"role\":\"ADMIN\"");
    }

    @Test
    void storeHoldsOnlyHashesAfterRefresh() throws Exception {
        Session s = loggedIn();
        String next =
                json.readTree(refresh(s.refreshToken()).getResponse().getContentAsString())
                        .get("refreshToken")
                        .asString();

        assertThat(sessions.revoke(Sha256.hex(next))).isInstanceOf(RotateResult.Ok.class);
        assertThat(sessions.revoke(next)).isInstanceOf(RotateResult.NotFound.class); // token rõ
        assertThat(RefreshTokens.isWellFormed(UUID.randomUUID().toString())).isFalse();
    }

    private UUID userId(Session s) {
        return jdbc.sql("SELECT id FROM app_user WHERE phone = :p")
                .param("p", "+84" + s.phone().substring(1))
                .query(UUID.class)
                .single();
    }

    @Test
    void logoutAllClosesRealtimeConnectionsButSingleLogoutDoesNot() throws Exception {
        Session s = loggedIn();
        Session other = loginAgain(s.phone());

        logout(s.refreshToken(), false);
        verify(realtime, never()).disconnect(userId(s));

        logout(other.refreshToken(), true);
        verify(realtime).disconnect(userId(s));
    }

    @Test
    void refreshOfADisabledUserClosesRealtimeConnections() throws Exception {
        Session s = loggedIn();
        UUID id = userId(s);
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE id = :id").param("id", id).update();

        refresh(s.refreshToken());

        verify(realtime).disconnect(id);
    }
}
