package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * T15: OTP, xác nhận, khóa sau 5 lần sai, hết hạn, reaper, đồng thời (F3, F4). Vùng nhạy cảm (tiền,
 * OTP). Dữ liệu giả.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "transfer.lock-timeout-ms=20000",
            "transfer.otp-expose=true"
        })
@org.springframework.test.context.ActiveProfiles("test")
class TransferOtpFlowTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired ConfirmTransferService confirm;
    @Autowired PendingOtpReaper reaper;
    @Autowired OtpStore otpStore;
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
        src = fx.account(user, 50_000_000);
        dst = fx.account(fx.user(), 0);
    }

    TransferResult pending(Acct from, long amount) {
        var r =
                service.create(
                        new CreateTransferCommand(
                                from.owner(),
                                "key-" + UUID.randomUUID(),
                                from.id(),
                                dst.number(),
                                Money.vnd(amount),
                                null,
                                "203.0.113.5"));
        assertThat(r.view().status()).isEqualTo(TransferStatus.PENDING_OTP);
        return r;
    }

    TransferResult confirm(UUID who, UUID ref, String otp) {
        return confirm.confirm(who, ref, otp, "203.0.113.5");
    }

    TransferException failure(Callable<?> c) {
        try {
            c.call();
        } catch (TransferException e) {
            return e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("expected TransferException");
    }

    static String wrong(String real) {
        return real.equals("000000") ? "111111" : "000000";
    }

    long audits(UUID ref, String type) {
        return fx.count(
                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND event_type = ?",
                ref,
                type);
    }

    @Test
    void issuesOtpWithoutMovingMoneyAndStoresOnlyHmac() {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        assertThat(r.httpStatus()).isEqualTo(202);
        assertThat(r.otp()).matches("[0-9]{6}");
        assertThat(r.view().otpExpiresAt()).isNotNull();
        assertThat(fx.balance(src.id())).isEqualByComparingTo("50000000");
        assertThat(fx.count("SELECT count(*) FROM ledger_entry WHERE transfer_id = ?", ref))
                .isZero();
        assertThat(otpStore.get(ref)).isPresent().get().asString().doesNotContain(r.otp());
        assertThat(audits(ref, "TRANSFER_OTP_ISSUED")).isEqualTo(1);
    }

    @Test
    void correctOtpCompletesOnceAndRepeatChangesNothing() {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        var done = confirm(user, ref, r.otp());
        assertThat(done.httpStatus()).isEqualTo(200);
        assertThat(done.view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(fx.balance(src.id())).isEqualByComparingTo("38000000");
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("12000000");
        assertThat(fx.count("SELECT count(*) FROM ledger_entry WHERE transfer_id = ?", ref))
                .isEqualTo(2);
        assertThat(otpStore.get(ref)).isEmpty();
        var again = confirm(user, ref, r.otp());
        assertThat(again.view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("12000000");
        assertThat(audits(ref, "TRANSFER_COMPLETED")).isEqualTo(1);
    }

    @Test
    void fifthWrongOtpLocksAndCorrectOtpIsRefusedWhileLocked() {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        for (int i = 1; i <= 4; i++) {
            assertThat(failure(() -> confirm(user, ref, wrong(r.otp()))).code())
                    .isEqualTo(TransferErrorCode.OTP_INVALID);
        }
        var fifth = failure(() -> confirm(user, ref, wrong(r.otp())));
        assertThat(fifth.code()).isEqualTo(TransferErrorCode.TRANSFER_LOCKED);
        assertThat(fifth.retryAfterSeconds()).isPositive();
        var locked = failure(() -> confirm(user, ref, r.otp()));
        assertThat(locked.code()).isEqualTo(TransferErrorCode.TRANSFER_LOCKED);
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("0");
        assertThat(audits(ref, "TRANSFER_OTP_WRONG")).isEqualTo(5);
        assertThat(audits(ref, "TRANSFER_LOCKED")).isEqualTo(1);
        // đang khóa thì không tạo được lệnh mới
        assertThat(
                        failure(() ->
                                        service.create(
                                                new CreateTransferCommand(
                                                        user,
                                                        "key-" + UUID.randomUUID(),
                                                        src.id(),
                                                        dst.number(),
                                                        Money.vnd(1000),
                                                        null,
                                                        null)))
                                .code())
                .isEqualTo(TransferErrorCode.TRANSFER_LOCKED);
    }

    @Test
    void correctOtpResetsTheFailureCounter() {
        var r = pending(src, 12_000_000);
        for (int i = 0; i < 3; i++) {
            failure(() -> confirm(user, r.view().transferRef(), wrong(r.otp())));
        }
        confirm(user, r.view().transferRef(), r.otp());
        var r2 = pending(src, 12_000_000);
        for (int i = 0; i < 4; i++) {
            assertThat(
                            failure(() -> confirm(user, r2.view().transferRef(), wrong(r2.otp())))
                                    .code())
                    .isEqualTo(TransferErrorCode.OTP_INVALID);
        }
    }

    @Test
    void correctOtpOnTheFifthAttemptDoesNotLeaveTheUserLocked() {
        var r = pending(src, 12_000_000);
        for (int i = 0; i < 4; i++) {
            failure(() -> confirm(user, r.view().transferRef(), wrong(r.otp())));
        }
        assertThat(confirm(user, r.view().transferRef(), r.otp()).view().status())
                .isEqualTo(TransferStatus.COMPLETED);
        var next =
                service.create(
                        new CreateTransferCommand(
                                user,
                                "key-" + UUID.randomUUID(),
                                src.id(),
                                dst.number(),
                                Money.vnd(1_000),
                                null,
                                null));
        assertThat(next.view().status()).isEqualTo(TransferStatus.COMPLETED);
    }

    @Test
    void missingOtpFailsTheOrderAsExpired() {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        otpStore.delete(ref);
        var res = confirm(user, ref, r.otp());
        assertThat(res.httpStatus()).isEqualTo(422);
        assertThat(res.view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(res.view().errorCode()).isEqualTo("OTP_EXPIRED");
        assertThat(fx.balance(src.id())).isEqualByComparingTo("50000000");
        assertThat(confirm(user, ref, r.otp()).view().status()).isEqualTo(TransferStatus.FAILED);
    }

    @Test
    void reaperFailsOverduePendingOrderAsSystem() {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        jdbc.sql("UPDATE transfer SET otp_expires_at = now() - interval '1 minute' WHERE id = :id")
                .param("id", ref)
                .update();
        assertThat(reaper.sweep()).isGreaterThanOrEqualTo(1);
        var t = confirm(user, ref, r.otp());
        assertThat(t.view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(t.view().errorCode()).isEqualTo("OTP_EXPIRED");
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND"
                                        + " event_type = 'TRANSFER_FAILED' AND user_id IS NULL",
                                ref))
                .isEqualTo(1);
        assertThat(fx.balance(src.id())).isEqualByComparingTo("50000000");
    }

    @Test
    void foreignUserGets404AndAnAuditRow() {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        UUID other = fx.user();
        assertThat(failure(() -> confirm(other, ref, r.otp())).code())
                .isEqualTo(TransferErrorCode.TRANSFER_NOT_FOUND);
        assertThat(audits(ref, "TRANSFER_ACCESS_DENIED")).isEqualTo(1);
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("0");
    }

    @Test
    void businessErrorAtConfirmFailsOrderWithoutLedger() {
        Acct small = fx.account(user, 15_000_000);
        var r = pending(small, 12_000_000);
        service.create(
                new CreateTransferCommand(
                        user,
                        "key-" + UUID.randomUUID(),
                        small.id(),
                        dst.number(),
                        Money.vnd(9_000_000),
                        null,
                        null));
        var res = confirm(user, r.view().transferRef(), r.otp());
        assertThat(res.view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(res.view().errorCode()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM ledger_entry WHERE transfer_id = ?",
                                r.view().transferRef()))
                .isZero();
        assertThat(fx.balance(small.id())).isEqualByComparingTo("6000000");
    }

    @Test
    void twoParallelConfirmsMoveMoneyOnce() throws Exception {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<java.util.concurrent.Future<TransferResult>> fs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                fs.add(pool.submit(() -> confirm(user, ref, r.otp())));
            }
            for (var f : fs) {
                assertThat(f.get().view().status()).isEqualTo(TransferStatus.COMPLETED);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("12000000");
        assertThat(fx.count("SELECT count(*) FROM ledger_entry WHERE transfer_id = ?", ref))
                .isEqualTo(2);
    }

    @Test
    void parallelGuessesAreCappedAtFiveComparisons() throws Exception {
        var r = pending(src, 12_000_000);
        UUID ref = r.view().transferRef();
        int n = 50;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<java.util.concurrent.Future<TransferErrorCode>> fs = new ArrayList<>();
        try {
            for (int i = 0; i < n; i++) {
                fs.add(pool.submit(() -> failure(() -> confirm(user, ref, wrong(r.otp()))).code()));
            }
            long invalid = 0;
            long locked = 0;
            for (var f : fs) {
                var code = f.get();
                if (code == TransferErrorCode.OTP_INVALID) {
                    invalid++;
                } else if (code == TransferErrorCode.TRANSFER_LOCKED) {
                    locked++;
                }
            }
            assertThat(invalid).isLessThanOrEqualTo(4);
            assertThat(invalid + locked).isEqualTo(n);
        } finally {
            pool.shutdownNow();
        }
        assertThat(audits(ref, "TRANSFER_OTP_WRONG")).isLessThanOrEqualTo(5);
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("0");
    }

    @Test
    void logsNeverContainOtpOrFullAccountNumbers() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        root.addAppender(appender);
        String otp;
        try {
            var r = pending(src, 12_000_000);
            otp = r.otp();
            failure(() -> confirm(user, r.view().transferRef(), wrong(otp)));
            confirm(user, r.view().transferRef(), otp);
        } finally {
            root.detachAppender(appender);
        }
        for (ILoggingEvent e : List.copyOf(appender.list)) {
            String text =
                    e.getFormattedMessage()
                            + (e.getThrowableProxy() == null
                                    ? ""
                                    : e.getThrowableProxy().getMessage());
            assertThat(text).doesNotContain(src.number()).doesNotContain(dst.number());
            assertThat(text).doesNotContain("otp=" + otp).doesNotContain("\"" + otp + "\"");
        }
    }
}
