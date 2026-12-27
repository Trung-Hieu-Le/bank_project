package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * Review M1: Redis lỗi phải FAIL-CLOSED (503, không ghi tiền, key được trả, confirm rollback).
 * Guard và OtpStore bị thay bằng mock ném đúng lỗi mà cài đặt Redis ném khi mất kết nối.
 */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "transfer.otp-expose=true"})
@org.springframework.test.context.ActiveProfiles("test")
class TransferRedisDownTest extends AbstractContainerTest {

    @MockitoBean TransferGuard guard;
    @MockitoBean OtpStore otpStore;
    @Autowired TransferService service;
    @Autowired ConfirmTransferService confirm;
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
        src = fx.account(user, 50_000_000);
        dst = fx.account(fx.user(), 0);
    }

    CreateTransferCommand cmd(String key, long amount) {
        return new CreateTransferCommand(
                user, key, src.id(), dst.number(), Money.vnd(amount), null, null);
    }

    static TransferException down() {
        return new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
    }

    @Test
    void guardDownRefusesOrderWithNoMoneyAndNoReservedKey() {
        doThrow(down()).when(guard).acquireRateSlot(any());
        String k = "key-" + UUID.randomUUID();
        var e =
                org.junit.jupiter.api.Assertions.assertThrows(
                        TransferException.class, () -> service.create(cmd(k, 1_000)));
        assertThat(e.code()).isEqualTo(TransferErrorCode.SERVICE_UNAVAILABLE);
        assertThat(idempotency.find(user, k)).isEmpty();
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE initiator_user_id = ?", user))
                .isZero();
        assertThat(fx.balance(src.id())).isEqualByComparingTo("50000000");
    }

    @Test
    void otpStoreDownOnIssueLeavesNoOrderAndFreesTheKey() {
        doThrow(down()).when(otpStore).put(any(), any(), any());
        String k = "key-" + UUID.randomUUID();
        var e =
                org.junit.jupiter.api.Assertions.assertThrows(
                        TransferException.class, () -> service.create(cmd(k, 12_000_000)));
        assertThat(e.code()).isEqualTo(TransferErrorCode.SERVICE_UNAVAILABLE);
        assertThat(idempotency.find(user, k)).isEmpty();
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE initiator_user_id = ?", user))
                .isZero();
    }

    @Test
    void guardDownOnConfirmRollsBackAndKeepsOrderPending() {
        var r = service.create(cmd("key-" + UUID.randomUUID(), 12_000_000));
        assertThat(r.view().status()).isEqualTo(TransferStatus.PENDING_OTP);
        when(guard.acquireOtpAttempt(any())).thenThrow(down());
        var e =
                org.junit.jupiter.api.Assertions.assertThrows(
                        TransferException.class,
                        () -> confirm.confirm(user, r.view().transferRef(), r.otp(), null));
        assertThat(e.code()).isEqualTo(TransferErrorCode.SERVICE_UNAVAILABLE);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM transfer WHERE id = ? AND status = 'PENDING_OTP'",
                                r.view().transferRef()))
                .isEqualTo(1);
        assertThat(fx.balance(src.id())).isEqualByComparingTo("50000000");
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("0");
    }
}
