package vn.mini.bank.account.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** T6: rate limit riêng (mặc định 5 lần/giờ), Redis thật. Replay không bị đếm. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class OpenAccountRateLimitTest extends AbstractContainerTest {

    @Autowired OpenAccountService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    @Test
    void sixthOpenInAnHourIsRateLimitedWithRetryAfter() {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        String replayKey = "key-" + UUID.randomUUID();
        service.open(user, replayKey, "203.0.113.9");
        for (int i = 0; i < 4; i++) {
            service.open(user, "key-" + UUID.randomUUID(), "203.0.113.9");
        }
        // replay không đếm rate limit
        service.open(user, replayKey, "203.0.113.9");
        assertThatThrownBy(() -> service.open(user, "key-" + UUID.randomUUID(), "203.0.113.9"))
                .isInstanceOfSatisfying(
                        AccountException.class,
                        e -> {
                            assertThat(e.code()).isEqualTo(AccountErrorCode.RATE_LIMITED);
                            assertThat(e.retryAfterSeconds()).isBetween(1L, 3600L);
                        });
        long accounts =
                jdbc.sql("SELECT count(*) FROM account WHERE owner_user_id = :u")
                        .param("u", user)
                        .query(Long.class)
                        .single();
        assertThat(accounts).isEqualTo(5);
    }
}
