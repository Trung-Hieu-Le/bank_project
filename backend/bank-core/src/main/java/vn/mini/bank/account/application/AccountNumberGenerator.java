package vn.mini.bank.account.application;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/** Số tài khoản 12 chữ số, chữ số đầu 1–9 (tránh dải {@code 0…} của tài khoản hệ thống). */
@Component
class AccountNumberGenerator {

    private final SecureRandom random = new SecureRandom();

    String next() {
        var sb = new StringBuilder(12);
        sb.append(1 + random.nextInt(9));
        for (int i = 1; i < 12; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }
}
