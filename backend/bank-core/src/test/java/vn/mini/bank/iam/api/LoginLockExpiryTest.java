package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;
import static vn.mini.bank.iam.api.LoginTestSupport.login;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.support.AbstractContainerTest;

/** TC-44: hết thời gian khóa thì đăng nhập lại được. Khóa 2 giây (TTL thật của Redis). */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "iam.login.lock-seconds=2"})
class LoginLockExpiryTest extends AbstractContainerTest {

    @Autowired AuthService auth;
    @Autowired IamExceptionHandler handler;

    @Test
    void lockEndsByItself() throws Exception {
        MockMvc mvc = LoginTestSupport.mvc(auth, handler);
        String phone = freshPhone();
        auth.register(new RegisterCommand(phone, PASSWORD, null));
        for (int i = 0; i < 5; i++) {
            login(mvc, phone, "Wrong1234");
        }
        assertThat(login(mvc, phone, PASSWORD).getResponse().getStatus()).isEqualTo(423);

        Thread.sleep(2_300);

        assertThat(login(mvc, phone, PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }
}
