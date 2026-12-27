package vn.mini.bank.account.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** Audit C-07: mở tài khoản bị rate limit được audit, tối đa 1 bản/phút/người dùng. */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "account.open-rate-limit-per-hour=1"})
class OpenAccountRateLimitAuditTest extends AbstractContainerTest {

    @Autowired OpenAccountService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    private UUID limitedUser(int rejections) {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        service.open(user, "key-" + UUID.randomUUID(), "203.0.113.9");
        for (int i = 0; i < rejections; i++) {
            assertThatThrownBy(() -> service.open(user, "key-" + UUID.randomUUID(), "203.0.113.9"))
                    .isInstanceOf(AccountException.class);
        }
        return user;
    }

    private long denials(UUID user) {
        return jdbc.sql(
                        "SELECT count(*) FROM audit_log WHERE user_id = :u AND event_type ="
                                + " 'ACCOUNT_OPEN_DENIED' AND result = 'DENIED' AND detail ="
                                + " 'RATE_LIMIT' AND client_ip = '203.0.113.9'")
                .param("u", user)
                .query(Long.class)
                .single();
    }

    @Test
    void repeatedRejectionsLeaveOneRecordPerUser() {
        UUID first = limitedUser(4);
        UUID second = limitedUser(1);
        assertThat(denials(first)).isEqualTo(1);
        assertThat(denials(second)).isEqualTo(1);
    }
}
