package vn.mini.bank.iam;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vn.mini.bank.iam.api.RegisterRequest;
import vn.mini.bank.iam.domain.IamLimits;
import vn.mini.bank.iam.domain.PhoneNumber;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * TC-06 (BD 8.2): hằng số {@link IamLimits} và validation của DTO phải khớp schema thật. DDL là SQL
 * tĩnh nên không import được hằng Java; test này là chỗ giữ hai nguồn khớp nhau.
 */
class LimitsMatchSchemaTest extends AbstractContainerTest {

    private static final String HASH_60 = "x".repeat(60); // giá trị giả
    private static final Validator VALIDATOR =
            Validation.buildDefaultValidatorFactory().getValidator();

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

    @Test
    void columnLengthsEqualLimits() throws Exception {
        try (Connection c = connect();
                PreparedStatement ps =
                        c.prepareStatement(
                                "SELECT column_name, character_maximum_length FROM information_schema.columns"
                                        + " WHERE table_name = 'app_user' AND column_name IN"
                                        + " ('phone','password_hash','display_name')")) {
            var lengths = new java.util.HashMap<String, Integer>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lengths.put(rs.getString(1), rs.getInt(2));
                }
            }
            assertThat(lengths)
                    .containsEntry("phone", IamLimits.PHONE_E164_LENGTH)
                    .containsEntry("password_hash", IamLimits.PASSWORD_HASH_LENGTH)
                    .containsEntry("display_name", IamLimits.DISPLAY_NAME_MAX);
        }
    }

    /**
     * Với mọi chuỗi dạng E.164 thử, {@code PhoneNumber} chấp nhận khi và chỉ khi CHECK của DB chấp
     * nhận.
     */
    @Test
    void phoneCheckConstraintAgreesWithPhoneNumber() throws Exception {
        // Đuôi ngẫu nhiên để không đụng số đã có trong DB dùng chung với test khác (UNIQUE).
        String tail = String.format("%07d", (System.nanoTime() / 1000) % 10_000_000);
        List<String> candidates = new ArrayList<>();
        for (int d = 0; d <= 9; d++) {
            candidates.add("+84" + d + tail + "1");
        }
        candidates.add("+8490000000"); // thiếu số
        candidates.add("+849" + tail + "11"); // thừa số (cũng vượt VARCHAR(12))
        candidates.add("+84a" + tail + "1");
        candidates.add("0900000001"); // chưa chuẩn hóa

        try (Connection c = connect()) {
            c.setAutoCommit(false);
            for (String phone : candidates) {
                boolean dbAccepts = insertAccepted(c, phone);
                assertThat(dbAccepts)
                        .as("DB và PhoneNumber phải thống nhất với %s", phone)
                        .isEqualTo(PhoneNumber.normalize(phone).filter(phone::equals).isPresent());
            }
            c.rollback();
        }
    }

    private static boolean insertAccepted(Connection c, String phone) throws SQLException {
        var sp = c.setSavepoint();
        try (PreparedStatement ps =
                c.prepareStatement(
                        "INSERT INTO app_user (id, phone, password_hash, role) VALUES (?, ?, ?, 'CUSTOMER')")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, phone);
            ps.setString(3, HASH_60);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            c.rollback(sp);
            // Chỉ vi phạm CHECK (23514) hoặc quá dài (22001) mới tính là "DB từ chối SĐT".
            // Lỗi khác (ví dụ trùng UNIQUE 23505) là lỗi của test, không được che.
            if ("23514".equals(e.getSQLState()) || "22001".equals(e.getSQLState())) {
                return false;
            }
            throw e;
        }
    }

    @Test
    void dtoBoundariesEqualLimits() {
        // mật khẩu: 7/8 ký tự
        assertThat(rules("0900000001", "Abcde12", null)).contains("PASSWORD_TOO_SHORT");
        assertThat(rules("0900000001", "Abcdef12", null)).isEmpty();
        // mật khẩu: 72/73 byte
        assertThat(rules("0900000001", "a1" + "b".repeat(IamLimits.PASSWORD_MAX_BYTES - 2), null))
                .isEmpty();
        assertThat(rules("0900000001", "a1" + "b".repeat(IamLimits.PASSWORD_MAX_BYTES - 1), null))
                .contains("PASSWORD_TOO_LONG");
        // họ tên: 100/101 ký tự
        assertThat(rules("0900000001", "Abcdef12", "a".repeat(IamLimits.DISPLAY_NAME_MAX)))
                .isEmpty();
        assertThat(rules("0900000001", "Abcdef12", "a".repeat(IamLimits.DISPLAY_NAME_MAX + 1)))
                .contains("DISPLAY_NAME_TOO_LONG");
        // SĐT: đầu vào dài quá PHONE_INPUT_MAX bị từ chối
        assertThat(rules("0" + "9".repeat(IamLimits.PHONE_INPUT_MAX), "Abcdef12", null))
                .contains("PHONE_INVALID");
    }

    private static List<String> rules(String phone, String password, String name) {
        return VALIDATOR.validate(new RegisterRequest(phone, password, name)).stream()
                .map(v -> v.getMessage())
                .toList();
    }
}
