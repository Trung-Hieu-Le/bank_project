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
 * Review TRF-M2 (FR-14, DD §6.3): lệnh từ ngưỡng OTP được kiểm sơ bộ ở bước tạo; vi phạm thì {@code
 * FAILED} ngay, không phát OTP, không động tới tiền. Dữ liệu giả.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "transfer.otp-expose=true",
            "transfer.max-per-transfer=20000000",
            "transfer.max-per-day=30000000"
        })
@org.springframework.test.context.ActiveProfiles("test")
class TransferOtpPrecheckTest extends AbstractContainerTest {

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
        src = fx.account(user, 100_000_000);
        dst = fx.account(fx.user(), 0);
    }

    private TransferResult create(Acct from, String to, long amount) {
        return service.create(
                new CreateTransferCommand(
                        user,
                        "key-" + UUID.randomUUID(),
                        from.id(),
                        to,
                        Money.vnd(amount),
                        null,
                        "203.0.113.5"));
    }

    private void close(Acct a) {
        jdbc.sql("UPDATE account SET status = 'CLOSED' WHERE id = :id")
                .param("id", a.id())
                .update();
    }

    private void assertRejectedAtCreation(TransferResult r, String code) {
        assertThat(r.httpStatus()).isEqualTo(422);
        assertThat(r.view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(r.view().errorCode()).isEqualTo(code);
        assertThat(r.otp()).isNull();
        UUID ref = r.view().transferRef();
        assertThat(fx.count("SELECT count(*) FROM ledger_entry WHERE transfer_id = ?", ref))
                .isZero();
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND"
                                        + " event_type = 'TRANSFER_OTP_ISSUED'",
                                ref))
                .isZero();
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE transfer_id = ? AND"
                                        + " detail = ?",
                                ref,
                                code))
                .isEqualTo(1);
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("0");
    }

    @Test
    void inactiveSourceFailsAtCreation() {
        close(src);
        assertRejectedAtCreation(create(src, dst.number(), 12_000_000), "SOURCE_ACCOUNT_INACTIVE");
    }

    @Test
    void insufficientFundsFailsAtCreation() {
        Acct small = fx.account(user, 11_000_000);
        assertRejectedAtCreation(create(small, dst.number(), 12_000_000), "INSUFFICIENT_FUNDS");
        assertThat(fx.balance(small.id())).isEqualByComparingTo("11000000");
    }

    @Test
    void dailyLimitFailsAtCreation() {
        create(src, dst.number(), 9_000_000);
        jdbc.sql("UPDATE daily_usage SET amount = 19000000 WHERE user_id = :u")
                .param("u", user)
                .update();
        var r = create(src, dst.number(), 12_000_000);
        assertThat(r.view().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(r.view().errorCode()).isEqualTo("DAILY_LIMIT_EXCEEDED");
        assertThat(r.otp()).isNull();
    }

    @Test
    void validOrderWithoutAnyUsageRowStillGetsAnOtp() {
        var r = create(src, dst.number(), 20_000_000);
        assertThat(r.view().status()).isEqualTo(TransferStatus.PENDING_OTP);
    }

    @Test
    void unknownDestinationFailsAtCreation() {
        assertRejectedAtCreation(
                create(src, "999999999999", 12_000_000), "DESTINATION_NOT_AVAILABLE");
    }

    @Test
    void inactiveDestinationFailsAtCreation() {
        close(dst);
        assertRejectedAtCreation(
                create(src, dst.number(), 12_000_000), "DESTINATION_NOT_AVAILABLE");
    }

    @Test
    void sameAccountFailsAtCreation() {
        assertRejectedAtCreation(create(src, src.number(), 12_000_000), "SAME_ACCOUNT");
    }
}
