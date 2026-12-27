package vn.mini.bank.interbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.interbank.application.CreateOutboundCommand;
import vn.mini.bank.interbank.application.OutboundResult;
import vn.mini.bank.interbank.application.OutboundTransferService;
import vn.mini.bank.interbank.application.PendingOtpExpiry;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.InterbankTransfer.Status;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.PolicyViolationException;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.ConfirmTransferService;
import vn.mini.bank.transfer.application.CreateTransferCommand;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;
import vn.mini.bank.transfer.application.TransferService;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * T6: tạo và xác nhận lệnh đi. Gateway được thay bằng mock; Kafka không chạy nên chỉ kiểm sự kiện
 * đã vào outbox. Dữ liệu giả.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "interbank.enabled=true",
            "interbank.internal-hmac-key=test-only-key-0123456789-abcdefghij",
            "transfer.events.kafka-enabled=true",
            "spring.kafka.bootstrap-servers=127.0.0.1:1",
            "spring.kafka.admin.auto-create=false",
            "spring.kafka.listener.auto-startup=false",
            "spring.kafka.producer.properties.max.block.ms=200",
            "transfer.otp-expose=true",
            "transfer.otp-threshold=1000000",
            "transfer.max-per-transfer=3000000",
            "transfer.max-per-day=4000000",
            "transfer.rate-limit-per-minute=20"
        })
@org.springframework.test.context.ActiveProfiles("test")
class OutboundTransferServiceTest extends AbstractContainerTest {

    private static final UUID CLEARING = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Autowired OutboundTransferService service;
    @Autowired TransferService internal;
    @Autowired ConfirmTransferService internalConfirm;
    @Autowired PendingOtpExpiry expiry;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @MockitoBean BeneficiaryDirectory directory;

    TransferFixtures fx;
    UUID user;
    Acct source;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        source = fx.account(user, 10_000_000);
        when(directory.accountName(any(), any())).thenReturn("NGUOI NHAN THU");
    }

    private static String key() {
        return "key-" + UUID.randomUUID();
    }

    private CreateOutboundCommand command(String key, long amount) {
        return new CreateOutboundCommand(
                user, key, source.id(), "DEMOB", "1234567890", Money.vnd(amount), "test", null);
    }

    private long entries(UUID ref) {
        return fx.count("SELECT count(*) FROM ledger_entry WHERE interbank_transfer_id = ?", ref);
    }

    private long usage() {
        return fx.count(
                "SELECT COALESCE(SUM(amount), 0)::bigint FROM daily_usage WHERE user_id = ?", user);
    }

    private long commands(UUID ref) {
        return fx.count(
                "SELECT count(*) FROM event_publication WHERE serialized_event LIKE ?",
                "%" + ref + "%");
    }

    @Test
    void belowThresholdDebitsIntoClearingAndStaysPending() {
        var clearingBefore = fx.balance(CLEARING);

        OutboundResult r = service.create(command(key(), 500_000));

        UUID ref = r.transfer().id();
        assertThat(r.transfer().status()).isEqualTo(Status.PENDING);
        assertThat(fx.balance(source.id())).isEqualByComparingTo("9500000");
        assertThat(fx.balance(CLEARING).subtract(clearingBefore)).isEqualByComparingTo("500000");
        assertThat(entries(ref)).isEqualTo(2);
        assertThat(usage()).isEqualTo(500_000);
        assertThat(commands(ref)).isEqualTo(1);
    }

    @Test
    void sameKeyReplaysWithoutSecondDebitAndDifferentContentIsRefused() {
        String key = key();
        UUID ref = service.create(command(key, 500_000)).transfer().id();

        OutboundResult again = service.create(command(key, 500_000));

        assertThat(again.replayed()).isTrue();
        assertThat(again.transfer().id()).isEqualTo(ref);
        assertThat(fx.balance(source.id())).isEqualByComparingTo("9500000");
        assertThatThrownBy(() -> service.create(command(key, 600_000)))
                .isInstanceOfSatisfying(
                        InterbankException.class,
                        e ->
                                assertThat(e.code())
                                        .isEqualTo(InterbankErrorCode.IDEMPOTENCY_KEY_REUSED));
    }

    @Test
    void parallelRequestsWithSameKeyDebitOnce() throws Exception {
        String key = key();
        List<Callable<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            tasks.add(() -> service.create(command(key, 500_000)).transfer().id());
        }
        try (var pool = Executors.newFixedThreadPool(5)) {
            var refs = new ArrayList<UUID>();
            for (var future : pool.invokeAll(tasks)) {
                refs.add(future.get());
            }
            assertThat(refs).containsOnly(refs.get(0));
        }
        assertThat(fx.balance(source.id())).isEqualByComparingTo("9500000");
        assertThat(usage()).isEqualTo(500_000);
    }

    @Test
    void businessFailureIsStoredAndMovesNoMoney() {
        source = fx.account(user, 100);

        OutboundResult r = service.create(command(key(), 500_000));

        assertThat(r.transfer().status()).isEqualTo(Status.FAILED);
        assertThat(r.transfer().errorCode()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(entries(r.transfer().id())).isZero();
        assertThat(commands(r.transfer().id())).isZero();
        assertThat(usage()).isZero();
    }

    @Test
    void otpFlowMovesMoneyOnlyAfterCorrectCode() {
        OutboundResult created = service.create(command(key(), 2_000_000));
        UUID ref = created.transfer().id();
        assertThat(created.transfer().status()).isEqualTo(Status.PENDING_OTP);
        assertThat(entries(ref)).isZero();

        String wrong = created.otp().equals("000000") ? "000001" : "000000";
        assertThatThrownBy(() -> service.confirm(user, ref, wrong, null))
                .isInstanceOf(PolicyViolationException.class);
        assertThat(fx.balance(source.id())).isEqualByComparingTo("10000000");

        var done = service.confirm(user, ref, created.otp(), null);
        var repeated = service.confirm(user, ref, created.otp(), null);

        assertThat(done.transfer().status()).isEqualTo(Status.PENDING);
        assertThat(repeated.transfer().status()).isEqualTo(Status.PENDING);
        assertThat(fx.balance(source.id())).isEqualByComparingTo("8000000");
        assertThat(entries(ref)).isEqualTo(2);
    }

    @Test
    void dailyLimitCountsInternalAndInterbankTogether() {
        Acct other = fx.account(fx.user(), 0);
        for (int i = 0; i < 4; i++) {
            internal.create(
                    new CreateTransferCommand(
                            user,
                            key(),
                            source.id(),
                            other.number(),
                            Money.vnd(900_000),
                            "t",
                            null));
        }

        OutboundResult r = service.create(command(key(), 500_000));

        assertThat(r.transfer().errorCode()).isEqualTo("DAILY_LIMIT_EXCEEDED");
        assertThat(usage()).isEqualTo(3_600_000);
    }

    @Test
    void concurrentOrdersCannotExceedDailyLimit() throws Exception {
        List<Callable<Status>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> service.create(command(key(), 900_000)).transfer().status());
        }
        try (var pool = Executors.newFixedThreadPool(8)) {
            long accepted = 0;
            for (var future : pool.invokeAll(tasks)) {
                accepted += future.get() == Status.PENDING ? 1 : 0;
            }
            assertThat(accepted).isEqualTo(4);
        }
        assertThat(usage()).isEqualTo(3_600_000);
        assertThat(fx.balance(source.id())).isEqualByComparingTo("6400000");
    }

    private void internalTransfer(Acct to, long amount) {
        internal.create(
                new CreateTransferCommand(
                        user, key(), source.id(), to.number(), Money.vnd(amount), "t", null));
    }

    /** Tiền được nhận: trả số tiền nếu lệnh đã ghi sổ, 0 nếu bị từ chối vì nghiệp vụ. */
    private long internalOrder(Acct to, long amount) {
        var created =
                internal.create(
                        new CreateTransferCommand(
                                user,
                                key(),
                                source.id(),
                                to.number(),
                                Money.vnd(amount),
                                "t",
                                null));
        if (created.view().status() == TransferStatus.PENDING_OTP) {
            created =
                    internalConfirm.confirm(
                            user, created.view().transferRef(), created.otp(), null);
        }
        return created.view().status() == TransferStatus.COMPLETED ? amount : 0;
    }

    private long interbankOrder(long amount) {
        var created = service.create(command(key(), amount));
        if (created.transfer().status() == Status.PENDING_OTP) {
            created = service.confirm(user, created.transfer().id(), created.otp(), null);
        }
        return created.transfer().status() == Status.PENDING ? amount : 0;
    }

    /**
     * Nội bộ và liên ngân hàng cùng lúc trên một tài khoản, có cả đường OTP: không deadlock, không
     * 503 (ngoại lệ làm test đỏ), tổng nhận không vượt hạn mức ngày, số dư khớp.
     */
    @RepeatedTest(3)
    void concurrentInternalAndInterbankStayConsistent() throws Exception {
        Acct other = fx.account(fx.user(), 0);
        List<Callable<Long>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> internalOrder(other, 600_000));
            tasks.add(() -> interbankOrder(600_000));
        }
        for (int i = 0; i < 2; i++) {
            tasks.add(() -> internalOrder(other, 1_100_000));
            tasks.add(() -> interbankOrder(1_100_000));
        }
        long accepted = 0;
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(tasks.size())) {
            var futures =
                    tasks.stream()
                            .map(task ->
                                    pool.submit(() -> {
                                        start.await();
                                        return task.call();
                                    }))
                            .toList();
            start.countDown();
            for (var future : futures) {
                accepted += future.get(60, TimeUnit.SECONDS);
            }
        }
        // Lệnh nhỏ nhất là 600k nên phần hạn mức còn thừa phải nhỏ hơn 1.1M.
        assertThat(accepted).isBetween(2_900_001L, 4_000_000L);
        assertThat(usage()).isEqualTo(accepted);
        assertThat(fx.balance(source.id()))
                .isEqualByComparingTo(BigDecimal.valueOf(10_000_000 - accepted));
    }

    @Test
    void fundsSpentBetweenCreateAndConfirmFailsWithoutEntries() {
        source = fx.account(user, 2_500_000);
        var created = service.create(command(key(), 2_000_000));
        internalTransfer(fx.account(fx.user(), 0), 900_000);

        var done = service.confirm(user, created.transfer().id(), created.otp(), null);

        assertThat(done.transfer().status()).isEqualTo(Status.FAILED);
        assertThat(done.transfer().errorCode()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(entries(created.transfer().id())).isZero();
        assertThat(commands(created.transfer().id())).isZero();
        assertThat(fx.balance(source.id())).isEqualByComparingTo("1600000");
        assertThat(usage()).isEqualTo(900_000);
    }

    @Test
    void dailyLimitUsedUpBetweenCreateAndConfirmFailsWithoutEntries() {
        var created = service.create(command(key(), 2_000_000));
        Acct other = fx.account(fx.user(), 0);
        for (int i = 0; i < 3; i++) {
            internalTransfer(other, 900_000);
        }

        var done = service.confirm(user, created.transfer().id(), created.otp(), null);

        assertThat(done.transfer().status()).isEqualTo(Status.FAILED);
        assertThat(done.transfer().errorCode()).isEqualTo("DAILY_LIMIT_EXCEEDED");
        assertThat(entries(created.transfer().id())).isZero();
        assertThat(usage()).isEqualTo(2_700_000);
        assertThat(fx.balance(source.id())).isEqualByComparingTo("7300000");
    }

    @Test
    void twoParallelConfirmsDebitOnce() throws Exception {
        var created = service.create(command(key(), 2_000_000));
        UUID ref = created.transfer().id();
        var start = new CountDownLatch(1);
        Callable<Status> confirm =
                () -> {
                    start.await();
                    return service.confirm(user, ref, created.otp(), null).transfer().status();
                };

        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(confirm);
            var second = pool.submit(confirm);
            start.countDown();
            assertThat(List.of(first.get(), second.get())).containsOnly(Status.PENDING);
        }

        assertThat(entries(ref)).isEqualTo(2);
        assertThat(commands(ref)).isEqualTo(1);
        assertThat(usage()).isEqualTo(2_000_000);
        assertThat(fx.balance(source.id())).isEqualByComparingTo("8000000");
    }

    @Test
    void otherUsersCannotUseTheAccountOrReadTheOrder() {
        UUID ref = service.create(command(key(), 500_000)).transfer().id();
        UUID stranger = fx.user();

        assertThatThrownBy(() -> service.get(stranger, ref, null))
                .isInstanceOfSatisfying(
                        InterbankException.class,
                        e -> assertThat(e.code()).isEqualTo(InterbankErrorCode.TRANSFER_NOT_FOUND));
        var theft =
                new CreateOutboundCommand(
                        stranger,
                        key(),
                        source.id(),
                        "DEMOB",
                        "1234567890",
                        Money.vnd(1),
                        null,
                        null);
        assertThatThrownBy(() -> service.create(theft))
                .isInstanceOfSatisfying(
                        InterbankException.class,
                        e -> assertThat(e.code()).isEqualTo(InterbankErrorCode.ACCOUNT_NOT_FOUND));
    }

    @Test
    void expiredOtpOrderBecomesFailed() {
        UUID ref = service.create(command(key(), 2_000_000)).transfer().id();
        jdbc.sql(
                        "UPDATE interbank_transfer SET otp_expires_at = now() - interval '1 second'"
                                + " WHERE id = :id")
                .param("id", ref)
                .update();

        assertThat(expiry.sweep()).isPositive();

        assertThat(service.get(user, ref, null).errorCode()).isEqualTo("OTP_EXPIRED");
        assertThat(entries(ref)).isZero();
    }
}
