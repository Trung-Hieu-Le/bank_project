package vn.mini.bank;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * T3b: V3 chạy sau V2; sổ cái bất biến + cân bằng lúc commit; idempotency, daily_usage, audit_log.
 */
class LedgerMigrationTest extends AbstractContainerTest {

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void exec(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            ps.executeUpdate();
        }
    }

    /** Tạo user, hai tài khoản và một lệnh COMPLETED (giá trị giả); trả {user, a, b, transfer}. */
    private static UUID[] fixture(Connection c, int n) throws SQLException {
        UUID u = UUID.randomUUID();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID t = UUID.randomUUID();
        exec(
                c,
                "INSERT INTO app_user (id, phone, password_hash, role) VALUES (?, ?, ?, 'CUSTOMER')",
                u,
                "+849"
                        + String.format(
                                "%08d", Math.abs(u.getLeastSignificantBits() % 100_000_000L)),
                "x".repeat(60));
        exec(
                c,
                "INSERT INTO account (id, owner_user_id, account_number, balance) VALUES (?, ?, ?, 100)",
                a,
                u,
                String.format("4%011d", n * 2L));
        exec(
                c,
                "INSERT INTO account (id, owner_user_id, account_number, balance) VALUES (?, ?, ?, 0)",
                b,
                u,
                String.format("4%011d", n * 2L + 1));
        exec(
                c,
                "INSERT INTO transfer (id, initiator_user_id, source_account_id, destination_account_id,"
                        + " destination_number, amount, status, completed_at)"
                        + " VALUES (?, ?, ?, ?, '000000000002', 10, 'COMPLETED', now())",
                t,
                u,
                a,
                b);
        return new UUID[] {u, a, b, t};
    }

    private static void entry(Connection c, UUID t, UUID acc, String dir, int amount)
            throws SQLException {
        exec(
                c,
                "INSERT INTO ledger_entry (id, transfer_id, account_id, direction, amount, currency)"
                        + " VALUES (?, ?, ?, ?, ?, 'VND')",
                UUID.randomUUID(),
                t,
                acc,
                dir,
                amount);
    }

    @Test
    void balancedEntriesCommitAndUnbalancedAreRejectedAtCommit() throws Exception {
        try (Connection c = connect()) {
            UUID[] f = fixture(c, 11);
            c.setAutoCommit(false);
            entry(c, f[3], f[1], "D", 10);
            entry(c, f[3], f[2], "C", 10);
            c.commit();

            UUID[] g = fixture(c, 12);
            c.setAutoCommit(false);
            entry(c, g[3], g[1], "D", 10);
            entry(c, g[3], g[2], "C", 9);
            assertThatThrownBy(c::commit).hasMessageContaining("ledger unbalanced");
            c.rollback();
        }
    }

    @Test
    void ledgerEntryIsAppendOnlyAndOneEntryPerDirection() throws Exception {
        try (Connection c = connect()) {
            UUID[] f = fixture(c, 13);
            // Một bút toán đơn lẻ không commit được (trigger cân bằng) nên ghi cả cặp trong một
            // transaction.
            c.setAutoCommit(false);
            entry(c, f[3], f[1], "D", 10);
            entry(c, f[3], f[2], "C", 10);
            c.commit();
            c.setAutoCommit(true);
            assertThatThrownBy(() -> entry(c, f[3], f[1], "D", 10))
                    .hasMessageContaining("uq_ledger_transfer_direction");
            assertThatThrownBy(() -> exec(c, "UPDATE ledger_entry SET amount = 1"))
                    .hasMessageContaining("append-only");
            assertThatThrownBy(() -> exec(c, "DELETE FROM ledger_entry"))
                    .hasMessageContaining("append-only");
        }
    }

    @Test
    void ledgerConstraintsAreEnforced() throws Exception {
        try (Connection c = connect()) {
            UUID[] f = fixture(c, 14);
            assertThatThrownBy(() -> entry(c, f[3], f[1], "D", 0))
                    .hasMessageContaining("ck_ledger_amount");
            assertThatThrownBy(() -> entry(c, f[3], f[1], "X", 1))
                    .hasMessageContaining("ck_ledger_direction");
        }
    }

    @Test
    void idempotencyRecordKeyIsUniquePerPrincipalAndRefMayAttachBeforeTransfer() throws Exception {
        try (Connection c = connect()) {
            UUID[] f = fixture(c, 15);
            String sql =
                    "INSERT INTO idempotency_record (principal_id, idempotency_key, request_hash, state,"
                            + " attempt_id, expires_at) VALUES (?, 'key-0000000000001', ?, 'IN_PROGRESS', ?,"
                            + " now() + interval '24 hours')";
            exec(c, sql, f[0], "a".repeat(64), UUID.randomUUID());
            assertThatThrownBy(() -> exec(c, sql, f[0], "a".repeat(64), UUID.randomUUID()))
                    .hasMessageContaining("pk_idempotency");
            assertThatThrownBy(() ->
                            exec(
                                    c,
                                    "UPDATE idempotency_record SET state='DONE' WHERE principal_id=?",
                                    f[0]))
                    .hasMessageContaining("ck_idempotency_done");

            // D9: FK transfer_ref hoãn, gắn ref trước khi dòng transfer tồn tại, commit sau khi đã
            // có
            c.setAutoCommit(false);
            UUID future = UUID.randomUUID();
            exec(
                    c,
                    "UPDATE idempotency_record SET transfer_ref=? WHERE principal_id=?",
                    future,
                    f[0]);
            assertThatThrownBy(c::commit).hasMessageContaining("transfer_ref");
            c.rollback();
        }
    }

    @Test
    void dailyUsageRejectsNegativeAndAuditLogHasTransferColumns() throws Exception {
        try (Connection c = connect()) {
            UUID[] f = fixture(c, 16);
            assertThatThrownBy(() ->
                            exec(
                                    c,
                                    "INSERT INTO daily_usage (user_id, usage_date, amount) VALUES (?, current_date, -1)",
                                    f[0]))
                    .hasMessageContaining("ck_daily_usage_amount");
            exec(
                    c,
                    "INSERT INTO audit_log (id, event_type, result, correlation_id, transfer_id, client_ip)"
                            + " VALUES (?, 'TRANSFER_COMPLETED', 'SUCCESS', 'test', ?, '203.0.113.7')",
                    UUID.randomUUID(),
                    f[3]);
        }
    }
}
