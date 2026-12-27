package vn.mini.bank.account.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/**
 * Review M1: hết thời gian chờ khóa (SQLState 55P03) phải thành 503, và không tạo gì. Một
 * transaction khác giữ {@code FOR UPDATE} trên dòng người dùng.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "account.lock-timeout-ms=300",
            "account.open-rate-limit-per-hour=100000"
        })
class OpenAccountLockTimeoutTest extends AbstractContainerTest {

    @Autowired OpenAccountService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired PlatformTransactionManager txManager;
    @Autowired JdbcClient jdbc;

    @Test
    void lockTimeoutBecomesServiceUnavailableAndCreatesNothing() throws Exception {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> holder =
                    pool.submit(() ->
                            new TransactionTemplate(txManager)
                                    .executeWithoutResult(s -> {
                                        jdbc.sql(
                                                        "SELECT id FROM app_user WHERE id = :id FOR UPDATE")
                                                .param("id", user)
                                                .query(UUID.class)
                                                .single();
                                        locked.countDown();
                                        try {
                                            release.await(30, TimeUnit.SECONDS);
                                        } catch (InterruptedException e) {
                                            Thread.currentThread().interrupt();
                                        }
                                    }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> service.open(user, "key-" + UUID.randomUUID(), "203.0.113.9"))
                    .isInstanceOfSatisfying(
                            AccountException.class,
                            e ->
                                    assertThat(e.code())
                                            .isEqualTo(AccountErrorCode.SERVICE_UNAVAILABLE));
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        long accounts =
                jdbc.sql("SELECT count(*) FROM account WHERE owner_user_id = :u")
                        .param("u", user)
                        .query(Long.class)
                        .single();
        assertThat(accounts).isZero();
    }
}
