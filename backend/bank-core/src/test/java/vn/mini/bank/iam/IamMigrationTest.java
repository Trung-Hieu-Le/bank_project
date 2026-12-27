package vn.mini.bank.iam;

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

/** P3: migration V1 chạy sạch; ràng buộc duy nhất SĐT, CHECK và trigger append-only hoạt động. */
class IamMigrationTest extends AbstractContainerTest {

    private static final String HASH_60 = "x".repeat(60); // giá trị giả, không phải hash thật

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

    private static void insertUser(Connection c, String phone, String role) throws SQLException {
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO app_user (id, phone, password_hash, role) VALUES (?, ?, ?, ?)")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, phone);
            ps.setString(3, HASH_60);
            ps.setString(4, role);
            ps.executeUpdate();
        }
    }

    private static UUID insertAudit(Connection c) throws SQLException {
        UUID id = UUID.randomUUID();
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO audit_log (id, event_type, result, correlation_id) VALUES (?, 'REGISTER', 'SUCCESS', 'test')")) {
            ps.setObject(1, id);
            ps.executeUpdate();
        }
        return id;
    }

    @Test
    void duplicatePhoneIsRejected() throws Exception {
        try (Connection c = connect()) {
            insertUser(c, "+84900000001", "CUSTOMER");
            assertThatThrownBy(() -> insertUser(c, "+84900000001", "CUSTOMER"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("uq_app_user_phone");
        }
    }

    @Test
    void invalidPhoneOrRoleIsRejected() throws Exception {
        try (Connection c = connect()) {
            assertThatThrownBy(() -> insertUser(c, "0900000002", "CUSTOMER"))
                    .hasMessageContaining("ck_app_user_phone");
            assertThatThrownBy(() -> insertUser(c, "+84900000003", "ROOT"))
                    .hasMessageContaining("ck_app_user_role");
        }
    }

    @Test
    void auditLogIsAppendOnly() throws Exception {
        try (Connection c = connect()) {
            UUID id = insertAudit(c);
            assertThatThrownBy(
                            () -> {
                                try (PreparedStatement ps =
                                        c.prepareStatement(
                                                "UPDATE audit_log SET detail = 'x' WHERE id = ?")) {
                                    ps.setObject(1, id);
                                    ps.executeUpdate();
                                }
                            })
                    .hasMessageContaining("append-only");
            assertThatThrownBy(
                            () -> {
                                try (PreparedStatement ps =
                                        c.prepareStatement("DELETE FROM audit_log WHERE id = ?")) {
                                    ps.setObject(1, id);
                                    ps.executeUpdate();
                                }
                            })
                    .hasMessageContaining("append-only");
            assertThat(id).isNotNull();
        }
    }
}
