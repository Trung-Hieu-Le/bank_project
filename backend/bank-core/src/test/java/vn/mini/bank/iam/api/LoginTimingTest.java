package vn.mini.bank.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static vn.mini.bank.iam.api.LoginTestSupport.PASSWORD;
import static vn.mini.bank.iam.api.LoginTestSupport.freshPhone;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import vn.mini.bank.iam.application.AuthService;
import vn.mini.bank.iam.application.LoginCommand;
import vn.mini.bank.iam.application.RegisterCommand;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.PhoneNumber;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.iam.domain.Sha256;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * TC-41 (NFR-02): đo thời gian đăng nhập sai với SĐT lạ và SĐT thật ở bcrypt cost thật (10).
 *
 * <p><b>Đây không phải ngưỡng chống timing-attack.</b> Ngưỡng thật chờ số đo (DD Q7). Test chỉ bảo
 * vệ khỏi việc ai đó bỏ bcrypt ở nhánh "không có user": khi đó SĐT lạ nhanh gấp hàng chục lần.
 * Trung vị hai nhóm phải cùng bậc (tỉ lệ trong [0.5; 2.0]). Số đo được in ra để chọn ngưỡng.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=10")
class LoginTimingTest extends AbstractContainerTest {

    private static final int WARMUP = 5;
    private static final int SAMPLES = 20;

    @Autowired AuthService auth;
    @Autowired SessionStore sessions;

    private long timeWrongLogin(String phone) {
        long t0 = System.nanoTime();
        try {
            auth.login(new LoginCommand(phone, "Wrong1234"));
        } catch (IamException expected) {
            // 401
        }
        return System.nanoTime() - t0;
    }

    private static double medianMs(List<Long> nanos) {
        List<Long> s = new ArrayList<>(nanos);
        Collections.sort(s);
        return s.get(s.size() / 2) / 1_000_000.0;
    }

    @Test
    void unknownPhoneAndWrongPasswordTakeTheSameOrderOfTime() {
        String known = freshPhone();
        auth.register(new RegisterCommand(known, PASSWORD, null));
        String knownKey = Sha256.hex(PhoneNumber.normalize(known).orElseThrow());

        List<Long> knownTimes = new ArrayList<>();
        List<Long> unknownTimes = new ArrayList<>();
        for (int i = 0; i < WARMUP + SAMPLES; i++) {
            sessions.clearFailures(knownKey); // không để bộ đếm chạm ngưỡng khóa làm lệch đo
            long k = timeWrongLogin(known);
            long u = timeWrongLogin(freshPhone());
            if (i >= WARMUP) {
                knownTimes.add(k);
                unknownTimes.add(u);
            }
        }
        double known50 = medianMs(knownTimes);
        double unknown50 = medianMs(unknownTimes);
        double ratio = unknown50 / known50;
        System.out.printf(
                "TC-41 đo: median sai-mật-khẩu=%.1f ms, median SĐT-lạ=%.1f ms, tỉ lệ=%.2f (cost 10, n=%d)%n",
                known50, unknown50, ratio, SAMPLES);

        assertThat(ratio).as("tỉ lệ thời gian SĐT lạ / sai mật khẩu").isBetween(0.5, 2.0);
    }
}
