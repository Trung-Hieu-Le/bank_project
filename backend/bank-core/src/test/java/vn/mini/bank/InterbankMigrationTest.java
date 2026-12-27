package vn.mini.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vn.mini.bank.support.AbstractContainerTest;

/** interbank T5 + F2: V9 nâng cấp DB đã có dữ liệu; ràng buộc tiền và trạng thái. Dữ liệu giả. */
class InterbankMigrationTest extends AbstractContainerTest {

    private static final UUID CLEARING = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final String DB = "interbank_migration";

    /** Lệnh nội bộ có bút toán, tạo ở V8 trước khi nâng cấp. */
    private static UUID oldTransfer;

    private static UUID user;
    private static UUID account;

    private static String url() {
        return POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + DB);
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(url(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    @BeforeAll
    static void upgradeFromV8() throws SQLException {
        try (Connection admin =
                        DriverManager.getConnection(
                                POSTGRES.getJdbcUrl(),
                                POSTGRES.getUsername(),
                                POSTGRES.getPassword());
                Statement s = admin.createStatement()) {
            s.execute("CREATE DATABASE " + DB);
        }
        flyway("8");
        try (Connection c = connect()) {
            user = UUID.randomUUID();
            account = UUID.randomUUID();
            UUID other = UUID.randomUUID();
            oldTransfer = UUID.randomUUID();
            exec(
                    c,
                    "INSERT INTO app_user (id, phone, password_hash, role)"
                            + " VALUES (?, '+84900000009', ?, 'CUSTOMER')",
                    user,
                    "x".repeat(60));
            String insertAccount =
                    "INSERT INTO account (id, owner_user_id, account_number, balance)"
                            + " VALUES (?, ?, ?, 100)";
            exec(c, insertAccount, account, user, "400000000001");
            exec(c, insertAccount, other, user, "400000000002");
            exec(
                    c,
                    "INSERT INTO transfer (id, initiator_user_id, source_account_id,"
                            + " destination_account_id, destination_number, amount, status,"
                            + " completed_at) VALUES (?, ?, ?, ?, '400000000002', 10, 'COMPLETED',"
                            + " now())",
                    oldTransfer,
                    user,
                    account,
                    other);
            c.setAutoCommit(false);
            internalEntry(c, oldTransfer, account, "D", 10);
            internalEntry(c, oldTransfer, other, "C", 10);
            c.commit();
        }
        flyway("latest");
    }

    private static void flyway(String target) {
        Flyway.configure()
                .dataSource(url(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .target(target)
                .load()
                .migrate();
    }

    private static void exec(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            ps.executeUpdate();
        }
    }

    private static long count(Connection c, String sql, Object arg) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, arg);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static void internalEntry(Connection c, UUID t, UUID acc, String dir, int amount)
            throws SQLException {
        exec(
                c,
                "INSERT INTO ledger_entry (id, transfer_id, account_id, direction, amount,"
                        + " currency) VALUES (?, ?, ?, ?, ?, 'VND')",
                UUID.randomUUID(),
                t,
                acc,
                dir,
                amount);
    }

    private static void entry(Connection c, UUID t, String kind, UUID acc, String dir, int amount)
            throws SQLException {
        exec(
                c,
                "INSERT INTO ledger_entry (id, interbank_transfer_id, posting_kind, account_id,"
                        + " direction, amount, currency) VALUES (?, ?, ?, ?, ?, ?, 'VND')",
                UUID.randomUUID(),
                t,
                kind,
                acc,
                dir,
                amount);
    }

    private static UUID outbound(Connection c, String status) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(
                c,
                "INSERT INTO interbank_transfer (id, direction, status, initiator_user_id,"
                        + " account_id, bank_code, external_account, amount, idempotency_key,"
                        + " request_hash, otp_expires_at, usage_date, next_query_at) VALUES (?,"
                        + " 'OUTBOUND', ?, ?, ?, 'DEMOB', '1234567890', 10, ?, ?, now(),"
                        + " CURRENT_DATE, now())",
                id,
                status,
                user,
                account,
                id.toString(),
                "a".repeat(64));
        return id;
    }

    private static void pair(Connection c, UUID t, String kind, int debit, int credit)
            throws SQLException {
        boolean reversal = "REVERSAL".equals(kind);
        c.setAutoCommit(false);
        try {
            entry(c, t, kind, reversal ? CLEARING : account, "D", debit);
            entry(c, t, kind, reversal ? account : CLEARING, "C", credit);
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    @Test
    void upgradeKeepsOldRowsAndAddsClearingAccount() throws Exception {
        try (Connection c = connect()) {
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM ledger_entry WHERE transfer_id = ?"
                                            + " AND posting_kind = 'ORIGINAL'",
                                    oldTransfer))
                    .isEqualTo(2);
            assertThat(
                            count(
                                    c,
                                    "SELECT count(*) FROM account WHERE id = ? AND is_system"
                                            + " AND account_number = '000000000001'",
                                    CLEARING))
                    .isEqualTo(1);
        }
    }

    @Test
    void unbalancedPostingIsRejectedForBothReferenceTypes() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING");
            assertThatThrownBy(() -> pair(c, t, "ORIGINAL", 10, 9))
                    .hasMessageContaining("ledger unbalanced");

            c.setAutoCommit(false);
            internalEntry(c, oldTransferWithoutEntries(c), account, "D", 10);
            assertThatThrownBy(c::commit).hasMessageContaining("ledger unbalanced");
            c.rollback();
        }
    }

    private static UUID oldTransferWithoutEntries(Connection c) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(
                c,
                "INSERT INTO transfer (id, source_account_id, destination_number, amount, status,"
                        + " otp_expires_at) VALUES (?, ?, '400000000002', 10, 'PENDING_OTP', now())",
                id,
                account);
        return id;
    }

    @Test
    void originalAndReversalAreSeparateAndEachOnlyOnce() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING");
            pair(c, t, "ORIGINAL", 10, 10);
            pair(c, t, "REVERSAL", 10, 10);

            assertThatThrownBy(() -> pair(c, t, "REVERSAL", 10, 10))
                    .hasMessageContaining("uq_ledger_ib");
        }
    }

    @Test
    void entryNeedsExactlyOneReferenceAndInternalCannotBeReversed() throws Exception {
        try (Connection c = connect()) {
            assertThatThrownBy(() -> entry(c, null, "ORIGINAL", account, "D", 10))
                    .hasMessageContaining("ck_ledger_one_ref");
            assertThatThrownBy(() ->
                            exec(
                                    c,
                                    "INSERT INTO ledger_entry (id, transfer_id, posting_kind,"
                                            + " account_id, direction, amount, currency) VALUES (?, ?,"
                                            + " 'REVERSAL', ?, 'D', 1, 'VND')",
                                    UUID.randomUUID(),
                                    oldTransferWithoutEntries(c),
                                    account))
                    .hasMessageContaining("ck_ledger_kind");
        }
    }

    @Test
    void statusCanOnlyMoveForward() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING_OTP");
            String move =
                    "UPDATE interbank_transfer SET status = ?, error_code = ?, completed_at ="
                            + " CASE WHEN ? THEN now() END WHERE id = ?";
            assertThatThrownBy(() -> exec(c, move, "COMPLETED", null, true, t))
                    .hasMessageContaining("illegal status change");
            exec(c, move, "PENDING", null, false, t);
            assertThatThrownBy(() -> exec(c, move, "PENDING_OTP", null, false, t))
                    .hasMessageContaining("illegal status change");
            exec(c, move, "FAILED", "PARTNER_REJECTED", false, t);
            assertThatThrownBy(() -> exec(c, move, "COMPLETED", null, true, t))
                    .hasMessageContaining("illegal status change");
        }
    }

    @Test
    void completedIsFinal() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING");
            exec(
                    c,
                    "UPDATE interbank_transfer SET status = 'COMPLETED', completed_at = now()"
                            + " WHERE id = ?",
                    t);

            assertThatThrownBy(() ->
                            exec(
                                    c,
                                    "UPDATE interbank_transfer SET status = 'FAILED', error_code ="
                                            + " 'X', completed_at = NULL WHERE id = ?",
                                    t))
                    .hasMessageContaining("illegal status change");
        }
    }

    /** Tổng theo lệnh cân (19 = 19) nhưng từng loại bút toán thì lệch. */
    @Test
    void eachPostingKindMustBalanceOnItsOwn() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING");
            c.setAutoCommit(false);
            entry(c, t, "ORIGINAL", account, "D", 10);
            entry(c, t, "ORIGINAL", CLEARING, "C", 9);
            entry(c, t, "REVERSAL", CLEARING, "D", 9);
            entry(c, t, "REVERSAL", account, "C", 10);

            assertThatThrownBy(c::commit).hasMessageContaining("ledger unbalanced");
            c.rollback();
        }
    }

    @Test
    void idempotencyKeyAndInboundPartnerIdAreUnique() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING");
            assertThatThrownBy(() ->
                            exec(
                                    c,
                                    "INSERT INTO interbank_transfer (id, direction, status,"
                                            + " initiator_user_id, account_id, bank_code,"
                                            + " external_account, amount, idempotency_key,"
                                            + " request_hash, usage_date, next_query_at) VALUES (?,"
                                            + " 'OUTBOUND', 'PENDING', ?, ?, 'DEMOB', '1234567890',"
                                            + " 10, ?, ?, CURRENT_DATE, now())",
                                    UUID.randomUUID(),
                                    user,
                                    account,
                                    t.toString(),
                                    "b".repeat(64)))
                    .hasMessageContaining("uq_ib_idem");
            String inbound =
                    "INSERT INTO interbank_transfer (id, direction, status, bank_code,"
                            + " external_account, amount, partner_txn_id, error_code) VALUES (?,"
                            + " 'INBOUND', 'FAILED', 'DEMOB', '1234567890', 10, 'P-1',"
                            + " 'ACCOUNT_NOT_FOUND')";
            exec(c, inbound, UUID.randomUUID());
            assertThatThrownBy(() -> exec(c, inbound, UUID.randomUUID()))
                    .hasMessageContaining("uq_ib_inbound");
        }
    }

    @Test
    void notificationNeedsKindForInterbankOnlyAndKeepsRefundSeparate() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING");
            String sql =
                    "INSERT INTO notification (id, user_id, account_id, interbank_transfer_id, kind,"
                            + " direction, amount, currency, account_masked, counterparty_masked,"
                            + " occurred_at) VALUES (?, ?, ?, ?, ?, 'DEBIT', 10, 'VND', '****',"
                            + " '****', now())";
            exec(c, sql, UUID.randomUUID(), user, account, t, "SENT");
            exec(c, sql, UUID.randomUUID(), user, account, t, "REFUNDED");

            assertThatThrownBy(() -> exec(c, sql, UUID.randomUUID(), user, account, t, "SENT"))
                    .hasMessageContaining("uq_notification_ib");
            assertThatThrownBy(() -> exec(c, sql, UUID.randomUUID(), user, account, t, null))
                    .hasMessageContaining("ck_notification_kind");
        }
    }

    @Test
    void orderContentCannotChangeAndRowsCannotBeDeleted() throws Exception {
        try (Connection c = connect()) {
            UUID t = outbound(c, "PENDING");
            String update = "UPDATE interbank_transfer SET %s WHERE id = ?";
            for (String change :
                    new String[] {
                        "amount = 11",
                        "external_account = '999999999'",
                        "account_id = NULL",
                        "request_hash = repeat('c', 64)",
                        "usage_date = CURRENT_DATE - 1"
                    }) {
                assertThatThrownBy(() -> exec(c, update.formatted(change), t))
                        .as(change)
                        .hasMessageContaining("immutable column changed");
            }
            exec(c, update.formatted("partner_txn_id = 'P-9'"), t);
            assertThatThrownBy(() -> exec(c, update.formatted("partner_txn_id = 'P-10'"), t))
                    .hasMessageContaining("immutable column changed");
            assertThatThrownBy(() -> exec(c, "DELETE FROM interbank_transfer WHERE id = ?", t))
                    .hasMessageContaining("delete is not allowed");
        }
    }

    @Test
    void reversalMustMirrorTheOriginal() throws Exception {
        try (Connection c = connect()) {
            UUID withoutOriginal = outbound(c, "PENDING");
            assertThatThrownBy(() -> pair(c, withoutOriginal, "REVERSAL", 10, 10))
                    .hasMessageContaining("reversal does not match original");

            UUID t = outbound(c, "PENDING");
            pair(c, t, "ORIGINAL", 10, 10);
            assertThatThrownBy(() -> pair(c, t, "REVERSAL", 9, 9))
                    .hasMessageContaining("reversal does not match original");
        }
    }

    @Test
    void inboundHasNoInitiatorAndPendingOutboundNeedsSchedule() throws Exception {
        try (Connection c = connect()) {
            assertThatThrownBy(() ->
                            exec(
                                    c,
                                    "INSERT INTO interbank_transfer (id, direction, status,"
                                            + " bank_code, external_account, amount, partner_txn_id,"
                                            + " error_code, idempotency_key) VALUES (?, 'INBOUND',"
                                            + " 'FAILED', 'DEMOB', '1234567890', 10, 'P-2', 'X', 'k')",
                                    UUID.randomUUID()))
                    .hasMessageContaining("ck_ib_inbound_no_initiator");

            UUID t = outbound(c, "PENDING_OTP");
            assertThatThrownBy(() ->
                            exec(
                                    c,
                                    "UPDATE interbank_transfer SET status = 'PENDING',"
                                            + " next_query_at = NULL WHERE id = ?",
                                    t))
                    .hasMessageContaining("ck_ib_pending_outbound");
        }
    }
}
