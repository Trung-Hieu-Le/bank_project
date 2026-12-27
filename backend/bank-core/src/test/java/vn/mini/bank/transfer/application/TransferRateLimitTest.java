package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;

/** T13: rate limit (FR-12) và bộ đếm/khóa OTP ở mức guard (Redis thật). Dữ liệu giả. */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "transfer.rate-limit-per-minute=3"})
class TransferRateLimitTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired TransferGuard guard;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    TransferFixtures fx;
    UUID user;
    Acct src;
    Acct dst;

    /** Cửa sổ rate limit là phút lịch: tránh chạy test qua ranh giới phút (flaky). */
    static void awaitFreshMinute() throws InterruptedException {
        long s = java.time.Instant.now().getEpochSecond() % 60;
        if (s >= 52) {
            Thread.sleep((61 - s) * 1000);
        }
    }

    @BeforeEach
    void setUp() throws InterruptedException {
        awaitFreshMinute();
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        src = fx.account(user, 5_000_000);
        dst = fx.account(fx.user(), 0);
    }

    CreateTransferCommand cmd(String key, long amount) {
        return new CreateTransferCommand(
                user, key, src.id(), dst.number(), Money.vnd(amount), null, "203.0.113.5");
    }

    @Test
    void fourthNewOrderInAMinuteIs429ButReplayIsNotCounted() {
        String first = "key-" + UUID.randomUUID();
        service.create(cmd(first, 1_000));
        service.create(cmd("key-" + UUID.randomUUID(), 1_000));
        service.create(cmd("key-" + UUID.randomUUID(), 1_000));
        // replay không tiêu suất
        assertThat(service.create(cmd(first, 1_000)).replayed()).isTrue();
        TransferException e = null;
        try {
            service.create(cmd("key-" + UUID.randomUUID(), 1_000));
        } catch (TransferException ex) {
            e = ex;
        }
        assertThat(e).isNotNull();
        assertThat(e.code()).isEqualTo(TransferErrorCode.RATE_LIMITED);
        assertThat(e.retryAfterSeconds()).isBetween(1L, 60L);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE user_id = ? AND event_type ="
                                        + " 'TRANSFER_RATE_LIMITED'",
                                user))
                .isEqualTo(1);
        // bị từ chối ở bước 5 thì chưa tiêu thụ key và chưa có lệnh
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE initiator_user_id = ?", user))
                .isEqualTo(3);
        // người dùng khác không bị ảnh hưởng
        Acct other = fx.account(fx.user(), 1_000_000);
        service.create(
                new CreateTransferCommand(
                        other.owner(),
                        "key-" + UUID.randomUUID(),
                        other.id(),
                        dst.number(),
                        Money.vnd(1_000),
                        null,
                        null));
    }

    @Test
    void otpAttemptCounterLocksAtFiveAndClearResets() {
        for (int i = 1; i <= 5; i++) {
            assertThat(guard.acquireOtpAttempt(user)).isEqualTo(i);
        }
        var e =
                org.junit.jupiter.api.Assertions.assertThrows(
                        TransferException.class, () -> guard.acquireOtpAttempt(user));
        assertThat(e.code()).isEqualTo(TransferErrorCode.TRANSFER_LOCKED);
        assertThat(e.retryAfterSeconds()).isBetween(1L, 900L);
        org.junit.jupiter.api.Assertions.assertThrows(
                TransferException.class, () -> guard.checkNotLocked(user));
        guard.clearOtpFailures(user);
        guard.checkNotLocked(user);
        assertThat(guard.acquireOtpAttempt(user)).isEqualTo(1);
    }
}
