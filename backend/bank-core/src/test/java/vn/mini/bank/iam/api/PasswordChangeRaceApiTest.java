package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;
import static vn.mini.bank.iam.api.LoginTestSupport.login;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * Review IAM-M3 (FR-08): xen kẽ có điều khiển giữa đổi mật khẩu với đăng nhập hoặc với một lần đổi
 * khác. PostgreSQL và Redis thật; thao tác "xen ngang" được chèn tại đúng lời gọi kho phiên nằm
 * giữa lúc kiểm mật khẩu cũ và lúc ghi. Dữ liệu giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@AutoConfigureMockMvc
class PasswordChangeRaceApiTest extends AbstractContainerTest {

    static final String NEW_PASSWORD = "Newpass99";

    @Autowired MockMvc mvc;
    @Autowired AuthService auth;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcClient jdbc;
    @MockitoSpyBean SessionStore sessions;

    @AfterEach
    void tearDown() {
        reset(sessions);
    }

    private void changeInDatabase(UUID id, String column, String value) {
        jdbc.sql("UPDATE app_user SET " + column + " = :v WHERE id = :id")
                .param("v", value)
                .param("id", id)
                .update();
    }

    /** Đăng nhập khi giữa lúc bcrypt và lúc tạo phiên có một thay đổi đã commit. */
    private void loginRacedBy(String column, String value) throws Exception {
        String phone = freshPhone();
        UUID id = auth.register(new RegisterCommand(phone, PASSWORD, null)).id();
        AtomicReference<String> tokenHash = new AtomicReference<>();
        doAnswer(
                        inv -> {
                            changeInDatabase(id, column, value);
                            sessions.revokeAll(id); // đúng thứ tự: commit xong rồi mới thu hồi
                            tokenHash.set(inv.getArgument(0));
                            return inv.callRealMethod();
                        })
                .when(sessions)
                .createSession(anyString(), any(), any());

        MvcResult r = login(mvc, phone, PASSWORD);

        assertThat(r.getResponse().getStatus()).isEqualTo(401);
        assertThat(r.getResponse().getContentAsString())
                .contains("INVALID_CREDENTIALS")
                .doesNotContain("accessToken", "refreshToken");
        // Phiên lỡ tạo không còn dùng được.
        assertThat(sessions.rotate(tokenHash.get(), "f".repeat(64), java.time.Duration.ofHours(1)))
                .isNotInstanceOf(vn.mini.bank.iam.domain.RotateResult.Ok.class);
    }

    @Test
    void loginDoesNotKeepASessionWhenThePasswordChangedMeanwhile() throws Exception {
        loginRacedBy("password_hash", encoder.encode(NEW_PASSWORD));
    }

    @Test
    void loginDoesNotKeepASessionWhenTheUserWasDisabledMeanwhile() throws Exception {
        loginRacedBy("status", "DISABLED");
    }

    @Test
    void secondConcurrentPasswordChangeDoesNotOverwriteTheFirst() {
        String phone = freshPhone();
        UUID id = auth.register(new RegisterCommand(phone, PASSWORD, null)).id();
        String winner = encoder.encode("Winner123");
        doAnswer(
                        inv -> {
                            changeInDatabase(id, "password_hash", winner);
                            return inv.callRealMethod();
                        })
                .when(sessions)
                .clearFailures(anyString());

        IamException failure = null;
        try {
            auth.changePassword(id, PASSWORD, NEW_PASSWORD);
        } catch (IamException e) {
            failure = e;
        }

        assertThat(
                        jdbc.sql("SELECT password_hash FROM app_user WHERE id = :id")
                                .param("id", id)
                                .query(String.class)
                                .single())
                .isEqualTo(winner);
        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo(IamErrorCode.INVALID_OLD_PASSWORD);
    }
}
