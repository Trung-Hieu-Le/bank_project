package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferStatus;

/** T8b: tạo lệnh dưới ngưỡng OTP, idempotency, các mã lỗi nghiệp vụ. Dữ liệu giả. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class TransferServiceTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired IdempotencyStore idempotency;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    TransferFixtures fx;
    UUID user;
    Acct src;
    Acct dst;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        src = fx.account(user, 5_000_000);
        dst = fx.account(fx.user(), 0);
    }

    static String key() {
        return "key-" + UUID.randomUUID();
    }

    CreateTransferCommand cmd(String key, Acct from, String toNumber, long amount) {
        return new CreateTransferCommand(
                from.owner(), key, from.id(), toNumber, Money.vnd(amount), "test", "203.0.113.5");
    }

    TransferErrorCode errorOf(CreateTransferCommand c) {
        return ((TransferException) catchThrowable(() -> service.create(c))).code();
    }

    private static Throwable catchThrowable(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            return t;
        }
        throw new AssertionError("expected exception");
    }

    @Test
    void completesAndWritesEverythingOnce() {
        String k = key();
        TransferResult r = service.create(cmd(k, src, dst.number(), 1_500_000));
        assertThat(r.httpStatus()).isEqualTo(200);
        assertThat(r.view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(r.view().destinationAccountMasked()).endsWith(dst.number().substring(8));
        assertThat(r.view().destinationAccountMasked()).doesNotContain(dst.number());
        assertThat(fx.balance(src.id())).isEqualByComparingTo("3500000");
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("1500000");
        UUID ref = r.view().transferRef();
        assertThat(fx.count("SELECT count(*) FROM ledger_entry WHERE transfer_id = ?", ref))
                .isEqualTo(2);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND"
                                        + " event_type = 'TRANSFER_COMPLETED' AND client_ip ="
                                        + " '203.0.113.5'",
                                ref))
                .isEqualTo(1);
        var rec = idempotency.find(user, k).orElseThrow();
        assertThat(rec.state()).isEqualTo(IdempotencyStore.State.DONE);
        assertThat(rec.transferRef()).isEqualTo(ref);
        assertThat(fx.count("SELECT amount FROM daily_usage WHERE user_id = ?", user))
                .isEqualTo(1_500_000);
    }

    @Test
    void sameKeySameBodyReplaysWithoutMovingMoneyAgain() {
        String k = key();
        var first = service.create(cmd(k, src, dst.number(), 1_000));
        var again = service.create(cmd(k, src, dst.number(), 1_000));
        assertThat(again.replayed()).isTrue();
        assertThat(again.view().transferRef()).isEqualTo(first.view().transferRef());
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("1000");
    }

    @Test
    void sameKeyDifferentBodyIsRejectedAndAudited() {
        String k = key();
        service.create(cmd(k, src, dst.number(), 1_000));
        assertThat(errorOf(cmd(k, src, dst.number(), 2_000)))
                .isEqualTo(TransferErrorCode.IDEMPOTENCY_KEY_REUSED);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE user_id = ? AND event_type ="
                                        + " 'TRANSFER_IDEMPOTENCY_MISMATCH'",
                                user))
                .isEqualTo(1);
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("1000");
    }

    @Test
    void inProgressReservationWithoutRefIs409() {
        String k = key();
        idempotency.reserve(
                user,
                k,
                vn.mini.bank.transfer.domain.RequestHash.of(src.id(), dst.number(), "1000", "test"),
                UUID.randomUUID(),
                java.time.Duration.ofHours(1));
        assertThat(errorOf(cmd(k, src, dst.number(), 1_000)))
                .isEqualTo(TransferErrorCode.REQUEST_IN_PROGRESS);
    }

    @Test
    void insufficientFundsRecordsFailedOrderAndReplaysIt() {
        String k = key();
        var r = service.create(cmd(k, src, dst.number(), 5_000_001));
        assertThat(r.httpStatus()).isEqualTo(422);
        assertThat(r.view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(r.view().errorCode()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(fx.balance(src.id())).isEqualByComparingTo("5000000");
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM ledger_entry WHERE transfer_id = ?",
                                r.view().transferRef()))
                .isZero();
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND"
                                        + " event_type = 'TRANSFER_FAILED'",
                                r.view().transferRef()))
                .isEqualTo(1);
        var again = service.create(cmd(k, src, dst.number(), 5_000_001));
        assertThat(again.replayed()).isTrue();
        assertThat(again.view().transferRef()).isEqualTo(r.view().transferRef());
        assertThat(again.httpStatus()).isEqualTo(422);
    }

    @Test
    void exactBalanceIsAllowed() {
        var r = service.create(cmd(key(), src, dst.number(), 5_000_000));
        assertThat(r.view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(fx.balance(src.id())).isEqualByComparingTo("0");
    }

    @Test
    void destinationProblemsAllGiveOneCode() {
        // không tồn tại
        assertThat(service.create(cmd(key(), src, "899999999999", 1_000)).view().errorCode())
                .isEqualTo("DESTINATION_NOT_AVAILABLE");
        // đã đóng
        Acct closed = fx.account(fx.user(), 0);
        jdbc.sql("UPDATE account SET status = 'CLOSED' WHERE id = :id")
                .param("id", closed.id())
                .update();
        assertThat(service.create(cmd(key(), src, closed.number(), 1_000)).view().errorCode())
                .isEqualTo("DESTINATION_NOT_AVAILABLE");
        // tài khoản hệ thống
        assertThat(service.create(cmd(key(), src, "000000000000", 1_000)).view().errorCode())
                .isEqualTo("DESTINATION_NOT_AVAILABLE");
        assertThat(fx.balance(src.id())).isEqualByComparingTo("5000000");
    }

    @Test
    void sameAccountFailsWithNullDestination() {
        var r = service.create(cmd(key(), src, src.number(), 1_000));
        assertThat(r.view().errorCode()).isEqualTo("SAME_ACCOUNT");
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM transfer WHERE id = ? AND"
                                        + " destination_account_id IS NULL",
                                r.view().transferRef()))
                .isEqualTo(1);
    }

    @Test
    void currencyMismatchFails() {
        UUID usd = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO account (id, owner_user_id, account_number, currency)"
                                + " VALUES (:id, :o, '899999990001', 'USD')")
                .param("id", usd)
                .param("o", fx.user())
                .update();
        assertThat(service.create(cmd(key(), src, "899999990001", 1_000)).view().errorCode())
                .isEqualTo("CURRENCY_MISMATCH");
    }

    @Test
    void sourceInactiveFails() {
        jdbc.sql("UPDATE account SET status = 'CLOSED' WHERE id = :id")
                .param("id", src.id())
                .update();
        assertThat(service.create(cmd(key(), src, dst.number(), 1_000)).view().errorCode())
                .isEqualTo("SOURCE_ACCOUNT_INACTIVE");
    }

    @Test
    void foreignSourceIs404WithoutAnyOrderAndKeyStaysFree() {
        Acct other = fx.account(fx.user(), 1_000_000);
        String k = key();
        var c =
                new CreateTransferCommand(
                        user, k, other.id(), dst.number(), Money.vnd(1_000), null, null);
        assertThat(errorOf(c)).isEqualTo(TransferErrorCode.ACCOUNT_NOT_FOUND);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM transfer WHERE source_account_id = ? AND initiator_user_id = ?",
                                other.id(),
                                user))
                .isZero();
        assertThat(idempotency.find(user, k)).isEmpty();
        assertThat(fx.balance(other.id())).isEqualByComparingTo("1000000");
    }

    @Test
    void otpThresholdIssuesPendingOrderAndMovesNoMoney() {
        Acct rich = fx.account(user, 20_000_000);
        var pending = service.create(cmd(key(), rich, dst.number(), 10_000_000));
        assertThat(pending.httpStatus()).isEqualTo(202);
        assertThat(pending.view().status()).isEqualTo(TransferStatus.PENDING_OTP);
        assertThat(fx.balance(rich.id())).isEqualByComparingTo("20000000");
        var ok = service.create(cmd(key(), rich, dst.number(), 9_999_999));
        assertThat(ok.view().status()).isEqualTo(TransferStatus.COMPLETED);
    }

    @Autowired TransferMoneyExecutor executor;

    @Test
    void executorWithLostFenceWritesNothing() {
        String k = key();
        UUID reservedAttempt = UUID.randomUUID();
        idempotency.reserve(
                user, k, "a".repeat(64), reservedAttempt, java.time.Duration.ofHours(1));
        var lost =
                new CreateTransfer(
                        UUID.randomUUID(),
                        user,
                        src.id(),
                        dst.id(),
                        dst.number(),
                        Money.vnd(1_000),
                        null,
                        UUID.randomUUID(), // attempt khác: đã mất quyền
                        k,
                        null);
        assertThatThrownBy(() -> executor.execute(lost))
                .isInstanceOf(TransferException.class)
                .extracting(e -> ((TransferException) e).code())
                .isEqualTo(TransferErrorCode.SERVICE_UNAVAILABLE);
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE id = ?", lost.transferId()))
                .isZero();
        assertThat(fx.balance(src.id())).isEqualByComparingTo("5000000");
        assertThat(idempotency.find(user, k).orElseThrow().transferRef()).isNull();
    }
}
