package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.LoginCommand;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * TC-45: 50 yêu cầu đăng nhập sai song song cùng một SĐT. Vì lần thử được đặt chỗ nguyên tử trước
 * bcrypt, đúng 4 yêu cầu nhận 401 và 46 yêu cầu nhận khóa (lần thứ 5 cũng nhận khóa). Chạy cho cả
 * Redis và in-memory.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
abstract class LoginConcurrencyContract extends AbstractContainerTest {

    private static final int N = 50;

    @Autowired AuthService auth;

    private enum Outcome {
        OK,
        INVALID,
        LOCKED
    }

    private Outcome attempt(String phone, String password) {
        try {
            auth.login(new LoginCommand(phone, password));
            return Outcome.OK;
        } catch (IamException e) {
            return e.code() == IamErrorCode.ACCOUNT_LOCKED ? Outcome.LOCKED : Outcome.INVALID;
        }
    }

    private List<Outcome> parallel(String phone, String password) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(N);
        try {
            CountDownLatch ready = new CountDownLatch(N);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Outcome>> fs = new ArrayList<>();
            for (int i = 0; i < N; i++) {
                fs.add(
                        pool.submit(() -> {
                            ready.countDown();
                            go.await();
                            return attempt(phone, password);
                        }));
            }
            ready.await();
            go.countDown();
            List<Outcome> out = new ArrayList<>();
            for (Future<Outcome> f : fs) {
                out.add(f.get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    private static long count(List<Outcome> l, Outcome o) {
        return l.stream().filter(x -> x == o).count();
    }

    @Test
    void parallelWrongPasswordsNeverGetMoreThanFourBcryptAnswersBeforeLock() throws Exception {
        String phone = freshPhone();
        auth.register(new RegisterCommand(phone, PASSWORD, null));

        List<Outcome> r = parallel(phone, "Wrong1234");

        assertThat(count(r, Outcome.INVALID)).isEqualTo(4);
        assertThat(count(r, Outcome.LOCKED)).isEqualTo(N - 4);
        assertThat(count(r, Outcome.OK)).isZero();
        // Đã khóa: mật khẩu đúng gửi song song sau đó vẫn bị từ chối hết.
        assertThat(count(parallel(phone, PASSWORD), Outcome.LOCKED)).isEqualTo(N);
    }

    @Test
    void sameForAPhoneThatIsNotRegistered() throws Exception {
        List<Outcome> r = parallel(freshPhone(), "Wrong1234");
        assertThat(count(r, Outcome.INVALID)).isEqualTo(4);
        assertThat(count(r, Outcome.LOCKED)).isEqualTo(N - 4);
    }
}
