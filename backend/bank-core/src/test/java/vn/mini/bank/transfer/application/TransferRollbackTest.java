package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferCompleted;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * T8c/T11: lỗi ở GIỮA luồng ghi (sau khi đã ghi lệnh, bút toán, trừ tiền) phải rollback toàn bộ:
 * không bút toán, không đổi số dư, không hạn mức ngày, không audit COMPLETED, không outbox; khóa
 * idempotency được trả nên gửi lại cùng key thành công. Lỗi được chèn bằng trigger Postgres tạm
 * thời hoặc listener ném lỗi (không mock repository).
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@Import(TransferRollbackTest.Faults.class)
class TransferRollbackTest extends AbstractContainerTest {

    static final AtomicBoolean LISTENER_FAILS = new AtomicBoolean();

    @TestConfiguration(proxyBeanMethods = false)
    static class Faults {
        @Bean
        FailingListener failingListener() {
            return new FailingListener();
        }
    }

    static class FailingListener {
        @EventListener
        void on(TransferCompleted e) {
            if (LISTENER_FAILS.get()) {
                throw new IllegalStateException("injected listener failure");
            }
        }
    }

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
        src = fx.account(user, 5_000_000);
        dst = fx.account(fx.user(), 0);
    }

    @AfterEach
    void cleanFaults() {
        LISTENER_FAILS.set(false);
        jdbc.sql("DROP TRIGGER IF EXISTS trg_fault_audit ON audit_log").update();
        jdbc.sql("DROP TRIGGER IF EXISTS trg_fault_account ON account").update();
        jdbc.sql("DROP FUNCTION IF EXISTS fault_raise()").update();
    }

    private void installFault(String table, String trigger, String when, String cond) {
        jdbc.sql(
                        "CREATE OR REPLACE FUNCTION fault_raise() RETURNS trigger AS $$ BEGIN"
                                + " RAISE EXCEPTION 'injected fault'; END $$ LANGUAGE plpgsql")
                .update();
        jdbc.sql(
                        "CREATE TRIGGER "
                                + trigger
                                + " BEFORE "
                                + when
                                + " ON "
                                + table
                                + " FOR EACH ROW "
                                + cond
                                + " EXECUTE FUNCTION fault_raise()")
                .update();
    }

    private CreateTransferCommand cmd(String key) {
        return new CreateTransferCommand(
                user, key, src.id(), dst.number(), Money.vnd(1_000_000), "rb", "203.0.113.5");
    }

    private long publications() {
        return fx.count("SELECT count(*) FROM event_publication");
    }

    /**
     * Chạy một lượt lỗi, kiểm không còn dấu vết, rồi gỡ lỗi và gửi lại cùng key phải thành công.
     */
    private void assertRolledBackThenRetrySucceeds(Runnable removeFault) {
        long ledgerBefore =
                fx.count(
                        "SELECT count(*) FROM ledger_entry WHERE account_id IN (?, ?)",
                        src.id(),
                        dst.id());
        long pubBefore = publications();
        String key = "rb-" + UUID.randomUUID();

        assertThatThrownBy(() -> service.create(cmd(key)))
                .isInstanceOf(TransferException.class)
                .extracting(e -> ((TransferException) e).code())
                .isEqualTo(TransferErrorCode.SERVICE_UNAVAILABLE);

        assertThat(fx.balance(src.id())).isEqualByComparingTo("5000000");
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("0");
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM ledger_entry WHERE account_id IN (?, ?)",
                                src.id(),
                                dst.id()))
                .isEqualTo(ledgerBefore);
        assertThat(fx.count("SELECT count(*) FROM transfer WHERE initiator_user_id = ?", user))
                .isZero();
        assertThat(fx.count("SELECT count(*) FROM daily_usage WHERE user_id = ?", user)).isZero();
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE user_id = ? AND event_type ="
                                        + " 'TRANSFER_COMPLETED'",
                                user))
                .isZero();
        assertThat(publications()).isEqualTo(pubBefore);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM idempotency_record WHERE principal_id = ?"
                                        + " AND idempotency_key = ?",
                                user,
                                key))
                .as("khóa idempotency được trả")
                .isZero();

        removeFault.run();
        TransferResult ok = service.create(cmd(key));
        assertThat(ok.view().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(fx.balance(src.id())).isEqualByComparingTo("4000000");
        assertThat(fx.balance(dst.id())).isEqualByComparingTo("1000000");
    }

    @Test
    void auditFailureRollsBackMoney() {
        installFault("audit_log", "trg_fault_audit", "INSERT", "");
        assertRolledBackThenRetrySucceeds(
                () -> jdbc.sql("DROP TRIGGER trg_fault_audit ON audit_log").update());
    }

    @Test
    void creditFailureAfterLedgerAndDebitRollsBackEverything() {
        // chỉ lỗi ở bước credit (tài khoản đích): debit và ledger đã chạy trước đó
        installFault(
                "account", "trg_fault_account", "UPDATE", "WHEN (NEW.id = '" + dst.id() + "')");
        assertRolledBackThenRetrySucceeds(
                () -> jdbc.sql("DROP TRIGGER trg_fault_account ON account").update());
    }

    @Test
    void eventListenerFailureRollsBackEverythingIncludingOutbox() {
        LISTENER_FAILS.set(true);
        assertRolledBackThenRetrySucceeds(() -> LISTENER_FAILS.set(false));
    }
}
