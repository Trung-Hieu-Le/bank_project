package vn.mini.bank.account.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.account.domain.AccountRow;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.CreateTransferCommand;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;
import vn.mini.bank.transfer.application.TransferService;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;

/**
 * T3–T7, T10 (open-account): mở, giới hạn, idempotency, song song, không deadlock với chuyển tiền.
 * Dữ liệu giả. Rate limit đặt lớn để không chặn các test giới hạn/song song.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "account.open-rate-limit-per-hour=100000",
            "transfer.otp-threshold=900000000000",
            "transfer.lock-timeout-ms=20000"
        })
class OpenAccountServiceTest extends AbstractContainerTest {

    @Autowired OpenAccountService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired TransferService transfers;
    @Autowired JdbcClient jdbc;

    private static String key() {
        return "key-" + UUID.randomUUID();
    }

    private int activeCount(UUID user) {
        return jdbc.sql(
                        "SELECT count(*) FROM account WHERE owner_user_id = :u AND status = 'ACTIVE'")
                .param("u", user)
                .query(Integer.class)
                .single();
    }

    private <T> List<T> parallel(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(tasks.size(), 16));
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> fs = new ArrayList<>();
            for (var t : tasks) {
                fs.add(
                        pool.submit(() -> {
                            go.await();
                            return t.call();
                        }));
            }
            go.countDown();
            List<T> out = new ArrayList<>();
            for (var f : fs) {
                out.add(f.get(60, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    private AccountErrorCode tryOpen(UUID user, String key) {
        try {
            service.open(user, key, "203.0.113.9");
            return null;
        } catch (AccountException e) {
            return e.code();
        }
    }

    @Test
    void opensZeroBalanceAccountWithoutLedgerEntries() {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID user = fx.user();
        AccountRow a = service.open(user, key(), "203.0.113.9");

        assertThat(a.ownerId()).isEqualTo(user);
        assertThat(a.accountNumber()).matches("^[1-9][0-9]{11}$");
        assertThat(a.currency()).isEqualTo("VND");
        assertThat(a.status()).isEqualTo("ACTIVE");
        assertThat(a.balance()).isEqualByComparingTo("0");
        long entries =
                jdbc.sql("SELECT count(*) FROM ledger_entry WHERE account_id = :a")
                        .param("a", a.id())
                        .query(Long.class)
                        .single();
        assertThat(entries).isZero();
        long audits =
                jdbc.sql(
                                "SELECT count(*) FROM audit_log WHERE event_type = 'ACCOUNT_OPENED'"
                                        + " AND user_id = :u AND detail NOT LIKE '%' || :n || '%'")
                        .param("u", user)
                        .param("n", a.accountNumber())
                        .query(Long.class)
                        .single();
        assertThat(audits).as("audit có, và không chứa số tài khoản đầy đủ").isEqualTo(1);
    }

    @Test
    void sameKeyReturnsSameAccountAndCreatesNoSecond() {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        String k = key();
        AccountRow first = service.open(user, k, "203.0.113.9");
        AccountRow again = service.open(user, k, "203.0.113.9");
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(activeCount(user)).isEqualTo(1);
    }

    @Test
    void eleventhAccountIsRejectedAndAudited() {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        for (int i = 0; i < 10; i++) {
            service.open(user, key(), "203.0.113.9");
        }
        assertThatThrownBy(() -> service.open(user, key(), "203.0.113.9"))
                .isInstanceOfSatisfying(
                        AccountException.class,
                        e ->
                                assertThat(e.code())
                                        .isEqualTo(AccountErrorCode.ACCOUNT_LIMIT_REACHED));
        assertThat(activeCount(user)).isEqualTo(10);
        long denied =
                jdbc.sql(
                                "SELECT count(*) FROM audit_log WHERE event_type ="
                                        + " 'ACCOUNT_OPEN_DENIED' AND user_id = :u")
                        .param("u", user)
                        .query(Long.class)
                        .single();
        assertThat(denied).isEqualTo(1);
    }

    @Test
    void replayStillWorksAfterReachingLimit() {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        String k = key();
        AccountRow first = service.open(user, k, "203.0.113.9");
        for (int i = 0; i < 9; i++) {
            service.open(user, key(), "203.0.113.9");
        }
        assertThat(service.open(user, k, "203.0.113.9").id()).isEqualTo(first.id());
    }

    @Test
    void parallelOpensNeverExceedLimit() throws Exception {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        List<Callable<AccountErrorCode>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String k = key();
            tasks.add(() -> tryOpen(user, k));
        }
        List<AccountErrorCode> results = parallel(tasks);
        assertThat(activeCount(user)).isEqualTo(10);
        assertThat(results.stream().filter(r -> r == null).count()).isEqualTo(10);
        assertThat(
                        results.stream()
                                .filter(r -> r == AccountErrorCode.ACCOUNT_LIMIT_REACHED)
                                .count())
                .isEqualTo(2);
    }

    @Test
    void parallelSameKeyCreatesExactlyOneAccount() throws Exception {
        UUID user = new TransferFixtures(jdbc, seeder).user();
        String k = key();
        List<Callable<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> service.open(user, k, "203.0.113.9").id());
        }
        List<UUID> ids = parallel(tasks);
        assertThat(ids.stream().distinct().count()).isEqualTo(1);
        assertThat(activeCount(user)).isEqualTo(1);
    }

    @Test
    void unknownUserIsUnauthenticated() {
        assertThat(tryOpen(UUID.randomUUID(), key())).isEqualTo(AccountErrorCode.UNAUTHENTICATED);
    }

    /**
     * D3: mở tài khoản song song với chuyển tiền và đổi mật khẩu của cùng người: không deadlock.
     */
    @Test
    void opensInParallelWithTransfersOfSameUserDoNotDeadlock() throws Exception {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID user = fx.user();
        Acct a = fx.account(user, 100_000_000);
        Acct b = fx.account(fx.user(), 0);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> new Opened(tryOpen(user, key())));
            tasks.add(() -> {
                try {
                    transfers.create(
                            new CreateTransferCommand(
                                    user,
                                    key(),
                                    a.id(),
                                    b.number(),
                                    Money.vnd(1000),
                                    null,
                                    "203.0.113.9"));
                    return new Transferred(null);
                } catch (TransferException e) {
                    return new Transferred(e.code());
                }
            });
            tasks.add(() ->
                    jdbc.sql("UPDATE app_user SET password_hash = :h WHERE id = :u")
                            .param("h", "y".repeat(60))
                            .param("u", user)
                            .update());
        }
        List<Object> results = parallel(tasks);
        List<AccountErrorCode> opens =
                results.stream()
                        .filter(r -> r instanceof Opened)
                        .map(r -> ((Opened) r).code())
                        .toList();
        List<TransferErrorCode> xfers =
                results.stream()
                        .filter(r -> r instanceof Transferred)
                        .map(r -> ((Transferred) r).code())
                        .toList();
        assertThat(opens).as("mở không được 503/500").hasSize(8).containsOnlyNulls();
        assertThat(xfers)
                .as("chuyển tiền không bị 503 do khóa/deadlock")
                .hasSize(8)
                .containsOnlyNulls();
        assertThat(activeCount(user)).as("1 tài khoản có sẵn + 8 mới").isEqualTo(9);
    }

    private record Opened(AccountErrorCode code) {}

    private record Transferred(TransferErrorCode code) {}
}
