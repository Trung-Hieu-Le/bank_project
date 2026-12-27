package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;

/** T11: hết thời gian chờ khóa → 503, key được trả lại, thử lại cùng key thành công. */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "transfer.lock-timeout-ms=300"})
class TransferLockTimeoutTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired IdempotencyStore store;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager tm;

    @Test
    void lockTimeoutReleasesKeyAndRetrySucceeds() throws Exception {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID user = fx.user();
        var a = fx.account(user, 5_000_000);
        var b = fx.account(fx.user(), 0);
        String key = "key-" + UUID.randomUUID();
        var cmd =
                new CreateTransferCommand(
                        user, key, a.id(), b.number(), Money.vnd(1000), null, "203.0.113.9");

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder =
                new Thread(() ->
                        new TransactionTemplate(tm)
                                .executeWithoutResult(s -> {
                                    jdbc.sql(
                                                    "SELECT id FROM account WHERE id = :id"
                                                            + " FOR UPDATE")
                                            .param("id", a.id())
                                            .query(UUID.class)
                                            .single();
                                    locked.countDown();
                                    try {
                                        release.await(30, TimeUnit.SECONDS);
                                    } catch (InterruptedException e) {
                                        Thread.currentThread().interrupt();
                                    }
                                }));
        holder.start();
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> service.create(cmd))
                    .isInstanceOfSatisfying(
                            TransferException.class,
                            e ->
                                    assertThat(e.code())
                                            .isEqualTo(TransferErrorCode.SERVICE_UNAVAILABLE));
        } finally {
            release.countDown();
            holder.join();
        }

        assertThat(store.find(user, key)).isEmpty();
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE initiator_user_id = ?", user))
                .isZero();
        assertThat(fx.balance(a.id())).isEqualByComparingTo("5000000");

        var retry = service.create(cmd);
        assertThat(retry.httpStatus()).isEqualTo(200);
        assertThat(fx.balance(a.id())).isEqualByComparingTo("4999000");
    }
}
