package vn.mini.bank;

import static org.assertj.core.api.Assertions.assertThat;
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

/** T3a: V2 chạy sạch sau V1; CHECK của account/transfer và trigger trạng thái cuối hoạt động. */
class AccountTransferMigrationTest extends AbstractContainerTest {

    private static final String HASH_60 = "x".repeat(60); // giá trị giả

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

    private static UUID user(Connection c) throws SQLException {
        UUID id = UUID.randomUUID();
        String phone = "+849" + String.format("%08d", Math.abs(id.hashCode()) % 100_000_000);
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO app_user (id, phone, password_hash, role) VALUES (?, ?, ?, 'CUSTOMER')")) {
            ps.setObject(1, id);
            ps.setString(2, phone);
            ps.setString(3, HASH_60);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID account(
            Connection c, UUID owner, String number, String balance, boolean system)
            throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO account (id, owner_user_id, is_system, account_number, balance) VALUES (?, ?, ?, ?, ?::numeric)")) {
            ps.setObject(1, id);
            ps.setObject(2, owner);
            ps.setBoolean(3, system);
            ps.setString(4, number);
            ps.setString(5, balance);
            ps.executeUpdate();
        }
        return id;
    }

    private static UUID transfer(
            Connection c, UUID user, UUID src, UUID dst, String amount, String status)
            throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO transfer (id, initiator_user_id, source_account_id, destination_account_id,"
                                + " destination_number, amount, status, error_code, otp_expires_at, completed_at)"
                                + " VALUES (?, ?, ?, ?, '000000000002', ?::numeric, ?,"
                                + " CASE WHEN ?='FAILED' THEN 'INSUFFICIENT_FUNDS' END,"
                                + " CASE WHEN ?='PENDING_OTP' THEN now() + interval '5 minutes' END,"
                                + " CASE WHEN ?='COMPLETED' THEN now() END)")) {
            ps.setObject(1, id);
            ps.setObject(2, user);
            ps.setObject(3, src);
            ps.setObject(4, dst);
            ps.setString(5, amount);
            ps.setString(6, status);
            ps.setString(7, status);
            ps.setString(8, status);
            ps.setString(9, status);
            ps.executeUpdate();
        }
        return id;
    }

    @Test
    void accountConstraintsAreEnforced() throws Exception {
        try (Connection c = connect()) {
            UUID u = user(c);
            assertThatThrownBy(() -> account(c, u, "12345", "0", false))
                    .hasMessageContaining("ck_account_number");
            assertThatThrownBy(() -> account(c, u, "100000000001", "-1", false))
                    .hasMessageContaining("ck_account_balance");
            assertThatThrownBy(() -> account(c, u, "100000000002", "1.5", false))
                    .hasMessageContaining("ck_account_scale");
            assertThatThrownBy(() -> account(c, null, "100000000003", "0", false))
                    .hasMessageContaining("ck_account_owner");
            account(c, u, "100000000004", "0", false);
            assertThatThrownBy(() -> account(c, u, "100000000004", "0", false))
                    .hasMessageContaining("uq_account_number");
        }
    }

    @Test
    void systemAccountMayGoNegative() throws Exception {
        try (Connection c = connect()) {
            assertThat(account(c, null, "900000000001", "-1000", true)).isNotNull();
        }
    }

    @Test
    void transferConstraintsAreEnforced() throws Exception {
        try (Connection c = connect()) {
            UUID u = user(c);
            UUID a = account(c, u, "200000000001", "100", false);
            UUID b = account(c, u, "200000000002", "0", false);
            assertThatThrownBy(() -> transfer(c, u, a, b, "0", "COMPLETED"))
                    .hasMessageContaining("ck_transfer_amount");
            assertThatThrownBy(() -> transfer(c, u, a, b, "1.5", "COMPLETED"))
                    .hasMessageContaining("ck_transfer_scale");
            assertThatThrownBy(() -> transfer(c, u, a, a, "1", "COMPLETED"))
                    .hasMessageContaining("ck_transfer_distinct");
            assertThatThrownBy(() -> transfer(c, u, a, b, "1", "WEIRD"))
                    .hasMessageContaining("ck_transfer_status");
            assertThat(transfer(c, u, a, b, "1", "PENDING_OTP")).isNotNull();
        }
    }

    @Test
    void finalTransferStatusCannotChange() throws Exception {
        try (Connection c = connect()) {
            UUID u = user(c);
            UUID a = account(c, u, "300000000001", "100", false);
            UUID b = account(c, u, "300000000002", "0", false);
            UUID done = transfer(c, u, a, b, "10", "COMPLETED");
            try (PreparedStatement ps =
                    c.prepareStatement(
                            "UPDATE transfer SET status='FAILED', error_code='X', completed_at=NULL WHERE id=?")) {
                ps.setObject(1, done);
                assertThatThrownBy(ps::executeUpdate).hasMessageContaining("is final");
            }
        }
    }
}
