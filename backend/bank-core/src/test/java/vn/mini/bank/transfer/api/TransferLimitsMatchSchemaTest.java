package vn.mini.bank.transfer.api;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.domain.TransferLimits;

/**
 * DD §3.1: hằng số/validation của API phải khớp schema thật (DDL là SQL tĩnh nên không import được
 * hằng Java; test này giữ hai nguồn khớp nhau).
 */
class TransferLimitsMatchSchemaTest extends AbstractContainerTest {

    private static final Validator VALIDATOR =
            Validation.buildDefaultValidatorFactory().getValidator();

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
    }

    private static int[] column(String table, String col, String field) throws Exception {
        try (Connection c =
                        DriverManager.getConnection(
                                POSTGRES.getJdbcUrl(),
                                POSTGRES.getUsername(),
                                POSTGRES.getPassword());
                PreparedStatement ps =
                        c.prepareStatement(
                                "SELECT character_maximum_length, numeric_precision, numeric_scale"
                                        + " FROM information_schema.columns WHERE table_name = ?"
                                        + " AND column_name = ?")) {
            ps.setString(1, table);
            ps.setString(2, col);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).as(table + "." + col).isTrue();
                return new int[] {rs.getInt(1), rs.getInt(2), rs.getInt(3)};
            }
        }
    }

    private static boolean valid(String number, String amount, String note) {
        return VALIDATOR
                .validate(new CreateTransferRequest(UUID.randomUUID(), number, amount, note))
                .isEmpty();
    }

    @Test
    void noteAndAccountNumberLengthsMatchColumns() throws Exception {
        assertThat(column("transfer", "note", "len")[0]).isEqualTo(140);
        assertThat(column("account", "account_number", "len")[0]).isEqualTo(12);
        assertThat(valid("123456789012", "1000", "x".repeat(140))).isTrue();
        assertThat(valid("123456789012", "1000", "x".repeat(141))).isFalse();
        assertThat(valid("12345678901", "1000", null)).isFalse();
        assertThat(valid("1234567890123", "1000", null)).isFalse();
    }

    @Test
    void amountDigitsMatchNumericPrecisionAndLimitsFit() throws Exception {
        for (String[] t : new String[][] {{"transfer", "amount"}, {"daily_usage", "amount"}}) {
            int[] p = column(t[0], t[1], "num");
            assertThat(p[1]).as(t[0]).isEqualTo(19);
            assertThat(p[2]).as(t[0]).isEqualTo(4);
        }
        int integerDigits = 19 - 4;
        assertThat(valid("123456789012", "9".repeat(integerDigits), null)).isTrue();
        assertThat(valid("123456789012", "9".repeat(integerDigits + 1), null)).isFalse();
        assertThat(TransferLimits.SCHEMA_MAX_EXCLUSIVE)
                .isEqualTo((long) Math.pow(10, integerDigits));
        var configured = new TransferLimits(500_000_000L, 1_000_000_000L, 10_000_000L);
        assertThat(configured.maxPerDay()).isLessThan(TransferLimits.SCHEMA_MAX_EXCLUSIVE);
    }
}
