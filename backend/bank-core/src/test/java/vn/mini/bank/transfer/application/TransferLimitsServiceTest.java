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
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * T8b: biên 500M/lệnh và 1B/ngày. Ngưỡng OTP được nâng lên để các số tiền lớn đi đường ghi sổ trực
 * tiếp (nhánh OTP là T15). Dữ liệu giả.
 */
@SpringBootTest(properties = {"iam.bcrypt-cost=4", "transfer.otp-threshold=900000000000"})
class TransferLimitsServiceTest extends AbstractContainerTest {

    @Autowired TransferService service;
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
        src = fx.account(user, 3_000_000_000L);
        dst = fx.account(fx.user(), 0);
    }

    private TransferResult send(long amount) {
        return service.create(
                new CreateTransferCommand(
                        user,
                        "key-" + UUID.randomUUID(),
                        src.id(),
                        dst.number(),
                        Money.vnd(amount),
                        null,
                        null));
    }

    @Test
    void perTransferLimitBoundary() {
        assertThat(send(500_000_000).view().status()).isEqualTo(TransferStatus.COMPLETED);
        var over = send(500_000_001);
        assertThat(over.view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(over.view().errorCode()).isEqualTo("PER_TRANSFER_LIMIT_EXCEEDED");
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND"
                                        + " event_type = 'TRANSFER_LIMIT_EXCEEDED' AND result ="
                                        + " 'DENIED'",
                                over.view().transferRef()))
                .isEqualTo(1);
    }

    @Test
    void dailyLimitBoundaryIsExactlyOneBillion() {
        assertThat(send(500_000_000).view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(send(499_999_999).view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(send(2).view().errorCode()).isEqualTo("DAILY_LIMIT_EXCEEDED");
        assertThat(send(1).view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(send(1).view().errorCode()).isEqualTo("DAILY_LIMIT_EXCEEDED");
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("1000000000");
    }

    @Test
    void failedOrdersDoNotConsumeDailyAllowance() {
        assertThat(send(500_000_001).view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM daily_usage WHERE user_id = ? AND amount > 0",
                                user))
                .isZero();
    }
}
