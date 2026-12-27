package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

/**
 * Audit C-08: truy cập nguồn/lịch sử của người khác và {@code ADMIN} tra mã không tồn tại đều để
 * lại dấu vết, câu trả lời 404 giữ nguyên. Dữ liệu giả.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
@org.springframework.test.context.ActiveProfiles("test")
class TransferAccessAuditTest extends AbstractContainerTest {

    @Autowired TransferService service;
    @Autowired TransferQueryService queries;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    TransferFixtures fx;
    UUID attacker;
    Acct victim;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        attacker = fx.user();
        victim = fx.account(fx.user(), 1_000_000);
    }

    private long audits(UUID user, String type, String result) {
        return fx.count(
                "SELECT count(*) FROM audit_log WHERE user_id = ? AND event_type = ? AND result = ?",
                user,
                type,
                result);
    }

    private void assertNotFound(Runnable r, TransferErrorCode code) {
        assertThatThrownBy(r::run)
                .isInstanceOfSatisfying(
                        TransferException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    private void transferFrom(UUID source) {
        service.create(
                new CreateTransferCommand(
                        attacker,
                        "key-" + UUID.randomUUID(),
                        source,
                        victim.number(),
                        Money.vnd(1000),
                        null,
                        "203.0.113.7"));
    }

    @Test
    void transferringFromSomeoneElsesAccountIsAudited() {
        assertNotFound(() -> transferFrom(victim.id()), TransferErrorCode.ACCOUNT_NOT_FOUND);
        assertThat(audits(attacker, "TRANSFER_ACCESS_DENIED", "DENIED")).isEqualTo(1);
    }

    @Test
    void unknownSourceAccountIsNotACrossOwnerEvent() {
        assertNotFound(() -> transferFrom(UUID.randomUUID()), TransferErrorCode.ACCOUNT_NOT_FOUND);
        assertThat(audits(attacker, "TRANSFER_ACCESS_DENIED", "DENIED")).isZero();
    }

    @Test
    void readingSomeoneElsesHistoryIsAudited() {
        assertNotFound(
                () -> queries.history(victim.id(), attacker, 0, 20, "203.0.113.7"),
                TransferErrorCode.ACCOUNT_NOT_FOUND);
        assertThat(audits(attacker, "TRANSFER_ACCESS_DENIED", "DENIED")).isEqualTo(1);
    }

    @Test
    void unknownHistoryAccountIsNotACrossOwnerEvent() {
        assertNotFound(
                () -> queries.history(UUID.randomUUID(), attacker, 0, 20, "203.0.113.7"),
                TransferErrorCode.ACCOUNT_NOT_FOUND);
        assertThat(audits(attacker, "TRANSFER_ACCESS_DENIED", "DENIED")).isZero();
    }

    @Test
    void adminLookupOfAMissingReferenceIsAudited() {
        UUID admin = fx.user();
        UUID ref = UUID.randomUUID();
        assertNotFound(
                () -> queries.adminGet(ref, admin, "203.0.113.7"),
                TransferErrorCode.TRANSFER_NOT_FOUND);
        assertThat(audits(admin, "TRANSFER_ADMIN_VIEW", "FAILURE")).isEqualTo(1);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM audit_log WHERE user_id = ? AND detail = ?",
                                admin,
                                "NOT_FOUND ref=" + ref))
                .isEqualTo(1);
    }
}
