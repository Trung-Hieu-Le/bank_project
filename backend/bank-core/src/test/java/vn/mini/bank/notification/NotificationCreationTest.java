package vn.mini.bank.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static vn.mini.bank.notification.NotificationTestSupport.awaitRows;
import static vn.mini.bank.notification.NotificationTestSupport.masked;
import static vn.mini.bank.notification.NotificationTestSupport.rows;
import static vn.mini.bank.notification.NotificationTestSupport.seedTransferOf;
import static vn.mini.bank.notification.NotificationTestSupport.transfer;

import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.notification.application.NotificationRecorder;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferCompleted;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.ConfirmTransferService;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;
import vn.mini.bank.transfer.application.TransferService;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * DD notification T1–T4, T12, T13 (Kafka tắt: listener trong process). Vùng nhạy cảm (số dư). Dữ
 * liệu giả.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "transfer.lock-timeout-ms=20000",
            "transfer.otp-expose=true"
        })
@ActiveProfiles("test")
class NotificationCreationTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired ConfirmTransferService confirm;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired ApplicationEventPublisher events;
    @Autowired TransactionTemplate tx;
    @Autowired MeterRegistry meters;
    @Autowired NotificationRecorder recorder;

    TransferFixtures fx;
    Acct src;
    Acct dst;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        src = fx.account(fx.user(), 50_000_000);
        dst = fx.account(fx.user(), 2_000_000);
    }

    @Test
    void bothSidesGetTheirOwnBalanceAfterAndTheSameNote() {
        UUID ref = transfer(service, src, dst, 500_000, "tien com").view().transferRef();

        var rows = awaitRows(jdbc, ref, 2);
        var debit = rows.get(0);
        var credit = rows.get(1);
        assertThat(debit.direction()).isEqualTo("DEBIT");
        assertThat(debit.userId()).isEqualTo(src.owner());
        assertThat(debit.accountId()).isEqualTo(src.id());
        assertThat(debit.amount()).isEqualByComparingTo("500000");
        assertThat(debit.balanceAfter()).isEqualByComparingTo("49500000");
        assertThat(debit.accountMasked()).isEqualTo(masked(src));
        assertThat(debit.counterpartyMasked()).isEqualTo(masked(dst));
        assertThat(debit.note()).isEqualTo("tien com");
        assertThat(debit.read()).isFalse();
        assertThat(credit.direction()).isEqualTo("CREDIT");
        assertThat(credit.userId()).isEqualTo(dst.owner());
        assertThat(credit.accountId()).isEqualTo(dst.id());
        assertThat(credit.amount()).isEqualByComparingTo("500000");
        assertThat(credit.balanceAfter()).isEqualByComparingTo("2500000");
        assertThat(credit.accountMasked()).isEqualTo(masked(dst));
        assertThat(credit.counterpartyMasked()).isEqualTo(masked(src));
        assertThat(credit.note()).isEqualTo("tien com");
        assertThat(credit.read()).isFalse();
    }

    @Test
    void otpConfirmedTransferAlsoCarriesBalancesAndNote() {
        var pending = transfer(service, src, dst, 15_000_000, "tien nha");
        assertThat(pending.view().status()).isEqualTo(TransferStatus.PENDING_OTP);
        UUID ref = pending.view().transferRef();
        assertThat(rows(jdbc, ref)).isEmpty();

        confirm.confirm(src.owner(), ref, pending.otp(), "203.0.113.5");

        var rows = awaitRows(jdbc, ref, 2);
        assertThat(rows.get(0).balanceAfter()).isEqualByComparingTo("35000000");
        assertThat(rows.get(1).balanceAfter()).isEqualByComparingTo("17000000");
        assertThat(rows).allSatisfy(r -> assertThat(r.note()).isEqualTo("tien nha"));
    }

    @Test
    void transferBetweenOwnAccountsGivesTheOwnerBothNotifications() {
        Acct second = fx.account(src.owner(), 0);

        UUID ref = transfer(service, src, second, 100_000, null).view().transferRef();

        var rows = awaitRows(jdbc, ref, 2);
        assertThat(rows).allSatisfy(r -> assertThat(r.userId()).isEqualTo(src.owner()));
        assertThat(rows.get(0).balanceAfter()).isEqualByComparingTo("49900000");
        assertThat(rows.get(1).balanceAfter()).isEqualByComparingTo("100000");
        assertThat(rows).allSatisfy(r -> assertThat(r.note()).isNull());
    }

    @Test
    void failedTransferCreatesNoNotification() {
        var failed = transfer(service, dst, src, 3_000_000, "qua so du");
        assertThat(failed.view().status()).isEqualTo(TransferStatus.FAILED);
        // Một lệnh thành công sau đó đã có thông báo thì lệnh lỗi cũng đã có đủ thời gian
        UUID ok = transfer(service, src, dst, 1_000, null).view().transferRef();
        awaitRows(jdbc, ok, 2);

        assertThat(rows(jdbc, failed.view().transferRef())).isEmpty();
    }

    @Test
    void systemAccountSideGetsNoRow() {
        UUID ref = seedTransferOf(jdbc, dst.id());
        // nguồn của lệnh cấp số dư mở là tài khoản hệ thống EQUITY
        UUID equity =
                jdbc.sql("SELECT source_account_id FROM transfer WHERE id = :id")
                        .param("id", ref)
                        .query(UUID.class)
                        .single();

        publish(ref, equity, dst.id());

        var rows = awaitRows(jdbc, ref, 1);
        assertThat(rows.get(0).direction()).isEqualTo("CREDIT");
        assertThat(rows.get(0).userId()).isEqualTo(dst.owner());
    }

    @Test
    void repeatedAndParallelDeliveryKeepsExactlyTwoRows() throws Exception {
        UUID ref = seedTransferOf(jdbc, dst.id());
        double before = meters.counter("notification_duplicate_total").count();
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Callable<Void>> calls = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                calls.add(() -> {
                    publish(ref, src.id(), dst.id());
                    return null;
                });
            }
            for (var f : pool.invokeAll(calls)) {
                f.get();
            }
        }

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() ->
                        assertThat(meters.counter("notification_duplicate_total").count() - before)
                                .isEqualTo(3));
        assertThat(rows(jdbc, ref)).hasSize(2);
    }

    @Test
    void concurrentTransfersFromOneAccountReportExactBalances() throws Exception {
        List<UUID> refs = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(5)) {
            List<Callable<UUID>> calls = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                calls.add(() -> transfer(service, src, dst, 100_000, null).view().transferRef());
            }
            for (var f : pool.invokeAll(calls)) {
                refs.add(f.get());
            }
        }

        List<BigDecimal> debit = new ArrayList<>();
        List<BigDecimal> credit = new ArrayList<>();
        for (UUID ref : refs) {
            var rows = awaitRows(jdbc, ref, 2);
            debit.add(rows.get(0).balanceAfter().stripTrailingZeros());
            credit.add(rows.get(1).balanceAfter().stripTrailingZeros());
        }
        List<BigDecimal> expectedDebit = new ArrayList<>();
        List<BigDecimal> expectedCredit = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            expectedDebit.add(BigDecimal.valueOf(50_000_000 - i * 100_000L).stripTrailingZeros());
            expectedCredit.add(BigDecimal.valueOf(2_000_000 + i * 100_000L).stripTrailingZeros());
        }
        assertThat(debit).containsExactlyInAnyOrderElementsOf(expectedDebit);
        assertThat(credit).containsExactlyInAnyOrderElementsOf(expectedCredit);
    }

    @Test
    void htmlAndSqlLookingNoteIsStoredVerbatim() {
        String note = "<script>alert(1)</script>'; DROP TABLE notification; -- ${x}";

        UUID ref = transfer(service, src, dst, 1_000, note).view().transferRef();

        assertThat(awaitRows(jdbc, ref, 2)).allSatisfy(r -> assertThat(r.note()).isEqualTo(note));
    }

    /**
     * NFR-02: ghi thông báo không được xin khóa trên dòng {@code account}. Nếu xin (vd qua FK) thì
     * nó chờ, và có thể deadlock với, đường tiền đang giữ {@code FOR UPDATE}.
     */
    @Test
    void recordingDoesNotWaitForAccountRowsLockedByTheMoneyPath() throws Exception {
        UUID ref = seedTransferOf(jdbc, dst.id());
        var event =
                TransferCompleted.of(
                        ref,
                        src.id(),
                        dst.id(),
                        Money.vnd(1_000),
                        Instant.parse("2026-12-24T03:00:00Z"),
                        null,
                        null,
                        null);
        try (var pool = Executors.newSingleThreadExecutor()) {
            tx.executeWithoutResult(s -> {
                jdbc.sql("SELECT id FROM account WHERE id IN (:a, :b) FOR UPDATE")
                        .param("a", src.id())
                        .param("b", dst.id())
                        .query(UUID.class)
                        .list();
                assertThatCode(() ->
                                pool.submit(() -> recorder.record(event)).get(5, TimeUnit.SECONDS))
                        .doesNotThrowAnyException();
            });
        }
        assertThat(rows(jdbc, ref)).hasSize(2);
    }

    private void publish(UUID ref, UUID source, UUID destination) {
        tx.executeWithoutResult(s ->
                events.publishEvent(
                        TransferCompleted.of(
                                ref,
                                source,
                                destination,
                                Money.vnd(1_000),
                                Instant.parse("2026-12-24T03:00:00Z"),
                                null,
                                null,
                                null)));
    }
}
