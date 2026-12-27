package vn.mini.bank.notification.infra;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.notification.domain.Notification;
import vn.mini.bank.notification.domain.NotificationRepository;

@Repository
class JdbcNotificationRepository implements NotificationRepository {

    private final JdbcClient jdbc;

    JdbcNotificationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(Notification n) {
        return jdbc.sql(
                                "INSERT INTO notification (id, user_id, account_id, transfer_id,"
                                        + " interbank_transfer_id, kind, direction, amount, currency, balance_after, note,"
                                        + " account_masked, counterparty_masked, occurred_at)"
                                        + " VALUES (:id, :user, :account, :transfer, :interbank, :kind,"
                                        + " :direction,"
                                        + " :amount, :currency, :balance, :note, :masked,"
                                        + " :counterparty, :at)"
                                        // Hai khóa duy nhất (nội bộ và liên ngân hàng) đều tính.
                                        + " ON CONFLICT DO NOTHING")
                        .param("id", n.id())
                        .param("user", n.userId())
                        .param("account", n.accountId())
                        .param("transfer", n.kind() == null ? n.transferId() : null, Types.OTHER)
                        .param("interbank", n.kind() == null ? null : n.transferId(), Types.OTHER)
                        .param("kind", n.kind() == null ? null : n.kind().name(), Types.VARCHAR)
                        .param("direction", n.direction().name())
                        .param("amount", n.amount().amount())
                        .param("currency", n.amount().currency().getCurrencyCode())
                        .param(
                                "balance",
                                n.balanceAfter() == null ? null : n.balanceAfter().amount(),
                                Types.NUMERIC)
                        .param("note", n.note(), Types.VARCHAR)
                        .param("masked", n.accountMasked())
                        .param("counterparty", n.counterpartyMasked())
                        .param("at", Timestamp.from(n.occurredAt()))
                        .update()
                == 1;
    }

    @Override
    public List<Notification> findByUser(UUID userId, int limit, long offset) {
        return jdbc.sql(
                        "SELECT * FROM notification WHERE user_id = :u"
                                + " ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .param("u", userId)
                .param("limit", limit)
                .param("offset", offset)
                .query(JdbcNotificationRepository::map)
                .list();
    }

    @Override
    public long countUnread(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE user_id = :u AND read_at IS NULL")
                .param("u", userId)
                .query(Long.class)
                .single();
    }

    @Override
    public boolean markRead(UUID userId, UUID id) {
        return jdbc.sql(
                                "UPDATE notification SET read_at = COALESCE(read_at, now())"
                                        + " WHERE id = :id AND user_id = :u")
                        .param("id", id)
                        .param("u", userId)
                        .update()
                == 1;
    }

    @Override
    public void markAllRead(UUID userId) {
        jdbc.sql(
                        "UPDATE notification SET read_at = now()"
                                + " WHERE user_id = :u AND read_at IS NULL")
                .param("u", userId)
                .update();
    }

    private static Notification map(ResultSet rs, int row) throws SQLException {
        String currency = rs.getString("currency").trim();
        BigDecimal balance = rs.getBigDecimal("balance_after");
        String kind = rs.getString("kind");
        return new Notification(
                rs.getObject("id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("account_id", UUID.class),
                rs.getObject(kind == null ? "transfer_id" : "interbank_transfer_id", UUID.class),
                Notification.Direction.valueOf(rs.getString("direction")),
                Money.of(rs.getBigDecimal("amount").toPlainString(), currency),
                balance == null ? null : Money.of(balance.toPlainString(), currency),
                rs.getString("note"),
                rs.getString("account_masked"),
                rs.getString("counterparty_masked"),
                rs.getTimestamp("occurred_at").toInstant(),
                rs.getTimestamp("read_at") != null,
                kind == null ? null : Notification.Kind.valueOf(kind));
    }
}
