package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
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
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.domain.SystemAccounts;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * T11 (đồng thời, bằng chứng cho ADR-0002): không deadlock, bảo toàn tiền, idempotency, hạn mức
 * ngày. Dữ liệu giả. Vùng nhạy cảm (tiền, khóa).
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "transfer.otp-threshold=900000000000",
            "transfer.lock-timeout-ms=20000"
        })
class TransferConcurrencyTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    private record Outcome(TransferResult result, TransferErrorCode error) {}

    private Outcome run(CreateTransferCommand c) {
        try {
            return new Outcome(service.create(c), null);
        } catch (TransferException e) {
            return new Outcome(null, e.code());
        }
    }

    private List<Outcome> parallel(List<CreateTransferCommand> cmds) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(cmds.size(), 16));
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Outcome>> fs = new ArrayList<>();
            for (var c : cmds) {
                Callable<Outcome> task =
                        () -> {
                            go.await();
                            return run(c);
                        };
                fs.add(pool.submit(task));
            }
            go.countDown();
            List<Outcome> out = new ArrayList<>();
            for (var f : fs) {
                out.add(f.get(60, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    private static CreateTransferCommand cmd(String key, Acct from, Acct to, long amount) {
        return new CreateTransferCommand(
                from.owner(), key, from.id(), to.number(), Money.vnd(amount), null, "203.0.113.9");
    }

    private static String key() {
        return "key-" + UUID.randomUUID();
    }

    @Test
    void crossTransfersBetweenSamePairNeitherDeadlockNorLoseMoney() throws Exception {
        var fx = new TransferFixtures(jdbc, seeder);
        Acct a = fx.account(fx.user(), 100_000_000);
        Acct b = fx.account(fx.user(), 100_000_000);
        List<CreateTransferCommand> cmds = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            cmds.add(cmd(key(), a, b, 1_000_000));
            cmds.add(cmd(key(), b, a, 400_000));
        }
        List<Outcome> out = parallel(cmds);

        assertThat(out).allSatisfy(o -> assertThat(o.error()).isNull());
        assertThat(out)
                .allSatisfy(o ->
                        assertThat(o.result().view().status()).isEqualTo(TransferStatus.COMPLETED));
        assertThat(fx.balance(a.id()))
                .isEqualByComparingTo(BigDecimal.valueOf(100_000_000 - 18_000_000));
        assertThat(fx.balance(b.id()))
                .isEqualByComparingTo(BigDecimal.valueOf(100_000_000 + 18_000_000));
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM ledger_entry WHERE account_id IN (?, ?)",
                                a.id(),
                                b.id()))
                // 2 dòng seed + 60 lệnh × 2 dòng
                .isEqualTo(2 + 120);
    }

    @Test
    void sameKeyHundredTimesCreatesOneTransfer() throws Exception {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID user = fx.user();
        Acct a = fx.account(user, 10_000_000);
        Acct b = fx.account(fx.user(), 0);
        String k = key();
        List<CreateTransferCommand> cmds = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            cmds.add(cmd(k, a, b, 1_000_000));
        }
        List<Outcome> out = parallel(cmds);

        assertThat(out)
                .allSatisfy(o -> {
                    if (o.error() != null) {
                        assertThat(o.error())
                                .isIn(
                                        TransferErrorCode.REQUEST_IN_PROGRESS,
                                        TransferErrorCode.SERVICE_UNAVAILABLE);
                    }
                });
        assertThat(out.stream().filter(o -> o.result() != null)).isNotEmpty();
        assertThat(
                        out.stream()
                                .filter(o -> o.result() != null)
                                .map(o -> o.result().view().transferRef())
                                .distinct())
                .hasSize(1);
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE initiator_user_id = ?", user))
                .isEqualTo(1);
        assertThat(fx.balance(a.id())).isEqualByComparingTo("9000000");
        assertThat(fx.balance(b.id())).isEqualByComparingTo("1000000");
    }

    @Test
    void parallelOrdersCannotExceedDailyLimit() throws Exception {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID user = fx.user();
        Acct a = fx.account(user, 3_000_000_000L);
        Acct b = fx.account(fx.user(), 0);
        List<CreateTransferCommand> cmds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            cmds.add(cmd(key(), a, b, 400_000_000));
        }
        List<Outcome> out = parallel(cmds);

        assertThat(out).allSatisfy(o -> assertThat(o.error()).isNull());
        long done =
                out.stream()
                        .filter(o -> o.result().view().status() == TransferStatus.COMPLETED)
                        .count();
        assertThat(done).isEqualTo(2);
        assertThat(
                        out.stream()
                                .filter(o -> o.result().view().status() == TransferStatus.FAILED)
                                .map(o -> o.result().view().errorCode()))
                .containsOnly("DAILY_LIMIT_EXCEEDED");
        assertThat(fx.balance(b.id())).isEqualByComparingTo("800000000");
    }

    @Test
    void fifteenDigitAmountFailsOrderInsteadOfServerError() {
        var fx = new TransferFixtures(jdbc, seeder);
        Acct a = fx.account(fx.user(), 1_000_000);
        Acct b = fx.account(fx.user(), 0);
        var r = service.create(cmd(key(), a, b, 999_999_999_999_999L));
        assertThat(r.httpStatus()).isEqualTo(422);
        assertThat(r.view().errorCode()).isEqualTo("PER_TRANSFER_LIMIT_EXCEEDED");
    }

    @Test
    void systemEquityAccountIsNeitherSourceNorDestination() {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID user = fx.user();
        Acct a = fx.account(user, 1_000_000);

        var toEquity =
                service.create(
                        new CreateTransferCommand(
                                user,
                                key(),
                                a.id(),
                                SystemAccounts.EQUITY_NUMBER,
                                Money.vnd(1000),
                                null,
                                "203.0.113.9"));
        assertThat(toEquity.view().errorCode()).isEqualTo("DESTINATION_NOT_AVAILABLE");

        var fromEquity =
                run(
                        new CreateTransferCommand(
                                user,
                                key(),
                                SystemAccounts.EQUITY_ID,
                                a.number(),
                                Money.vnd(1000),
                                null,
                                "203.0.113.9"));
        assertThat(fromEquity.error()).isEqualTo(TransferErrorCode.ACCOUNT_NOT_FOUND);
    }
}
