package vn.mini.bank.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.CreateTransferCommand;
import vn.mini.bank.transfer.application.TransferResult;
import vn.mini.bank.transfer.application.TransferService;

/** Đọc bảng {@code notification} cho test. Dữ liệu giả. */
final class NotificationTestSupport {

    record Row(
            UUID userId,
            UUID accountId,
            String direction,
            BigDecimal amount,
            BigDecimal balanceAfter,
            String note,
            String accountMasked,
            String counterpartyMasked,
            boolean read) {}

    private NotificationTestSupport() {}

    static TransferResult transfer(
            TransferService service, Acct from, Acct to, long amount, String note) {
        return service.create(
                new CreateTransferCommand(
                        from.owner(),
                        "key-" + UUID.randomUUID(),
                        from.id(),
                        to.number(),
                        Money.vnd(amount),
                        note,
                        "203.0.113.5"));
    }

    static List<Row> rows(JdbcClient jdbc, UUID transferId) {
        return jdbc.sql("SELECT * FROM notification WHERE transfer_id = :t ORDER BY direction DESC")
                .param("t", transferId)
                .query((rs, n) ->
                        new Row(
                                rs.getObject("user_id", UUID.class),
                                rs.getObject("account_id", UUID.class),
                                rs.getString("direction"),
                                rs.getBigDecimal("amount"),
                                rs.getBigDecimal("balance_after"),
                                rs.getString("note"),
                                rs.getString("account_masked"),
                                rs.getString("counterparty_masked"),
                                rs.getTimestamp("read_at") != null))
                .list();
    }

    /** Chờ đủ số dòng (listener chạy bất đồng bộ); DEBIT đứng trước CREDIT. */
    static List<Row> awaitRows(JdbcClient jdbc, UUID transferId, int expected) {
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(rows(jdbc, transferId)).hasSize(expected));
        return rows(jdbc, transferId);
    }

    static String masked(Acct a) {
        return "*".repeat(a.number().length() - 4) + a.number().substring(a.number().length() - 4);
    }

    /** Lệnh cấp số dư mở của một tài khoản: có dòng {@code transfer} thật, không phát sự kiện. */
    static UUID seedTransferOf(JdbcClient jdbc, UUID accountId) {
        return jdbc.sql(
                        "SELECT id FROM transfer WHERE destination_account_id = :a"
                                + " AND initiator_user_id IS NULL")
                .param("a", accountId)
                .query(UUID.class)
                .single();
    }
}
