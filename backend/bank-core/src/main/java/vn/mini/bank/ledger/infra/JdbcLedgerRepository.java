package vn.mini.bank.ledger.infra;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mini.bank.ledger.domain.LedgerRepository;

/** Chỉ INSERT: bảng {@code ledger_entry} bất biến (trigger chặn UPDATE/DELETE). */
@Repository
class JdbcLedgerRepository implements LedgerRepository {

    private final JdbcClient jdbc;

    JdbcLedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(
            UUID id,
            UUID transferId,
            UUID accountId,
            char direction,
            BigDecimal amount,
            String currency) {
        jdbc.sql(
                        "INSERT INTO ledger_entry (id, transfer_id, account_id, direction, amount, currency)"
                                + " VALUES (:id, :t, :a, :d, :amt, :cur)")
                .param("id", id)
                .param("t", transferId)
                .param("a", accountId)
                .param("d", String.valueOf(direction))
                .param("amt", amount)
                .param("cur", currency)
                .update();
    }

    @Override
    public void insertInterbank(
            UUID id,
            UUID interbankTransferId,
            String kind,
            UUID accountId,
            char direction,
            BigDecimal amount,
            String currency) {
        jdbc.sql(
                        "INSERT INTO ledger_entry (id, interbank_transfer_id, posting_kind,"
                                + " account_id, direction, amount, currency)"
                                + " VALUES (:id, :t, :k, :a, :d, :amt, :cur)")
                .param("id", id)
                .param("t", interbankTransferId)
                .param("k", kind)
                .param("a", accountId)
                .param("d", String.valueOf(direction))
                .param("amt", amount)
                .param("cur", currency)
                .update();
    }

    @Override
    public List<HistoryRow> history(UUID accountId, int offset, int limit) {
        // Hai nhánh cùng sắp theo thời điểm ghi bút toán để phân trang trên tập đã gộp.
        return jdbc.sql(
                        "SELECT * FROM ("
                                + "SELECT e.id AS entry_id, e.created_at, e.transfer_id AS ref,"
                                + " e.direction, e.amount, e.currency, t.completed_at AS shown_at,"
                                + " cp.account_number AS counterparty, 'INTERNAL' AS source,"
                                + " t.status, NULL AS bank_code, e.posting_kind"
                                + " FROM ledger_entry e"
                                + " JOIN transfer t ON t.id = e.transfer_id"
                                + " JOIN ledger_entry o ON o.transfer_id = e.transfer_id"
                                + " AND o.direction <> e.direction"
                                + " JOIN account cp ON cp.id = o.account_id"
                                + " WHERE e.account_id = :id AND t.status = 'COMPLETED'"
                                + " UNION ALL "
                                + "SELECT e.id, e.created_at, e.interbank_transfer_id,"
                                + " e.direction, e.amount, e.currency, e.created_at,"
                                // Lệnh đến: external_account là tài khoản của chính mình.
                                + " CASE WHEN i.direction = 'OUTBOUND' THEN i.external_account"
                                + " END, 'INTERBANK', i.status, i.bank_code, e.posting_kind"
                                + " FROM ledger_entry e"
                                + " JOIN interbank_transfer i ON i.id = e.interbank_transfer_id"
                                + " WHERE e.account_id = :id"
                                + ") h ORDER BY created_at DESC, entry_id DESC"
                                + " LIMIT :limit OFFSET :offset")
                .param("id", accountId)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, n) ->
                        new HistoryRow(
                                rs.getObject("ref", UUID.class),
                                rs.getString("direction").charAt(0),
                                rs.getString("counterparty"),
                                rs.getBigDecimal("amount"),
                                rs.getString("currency").trim(),
                                rs.getObject("shown_at", OffsetDateTime.class).toInstant(),
                                rs.getString("source"),
                                rs.getString("status"),
                                rs.getString("bank_code"),
                                rs.getString("posting_kind")))
                .list();
    }

    @Override
    public List<Mismatch> findBalanceMismatches() {
        return jdbc.sql(
                        "SELECT a.id, a.balance, COALESCE(SUM(CASE e.direction WHEN 'C' THEN"
                                + " e.amount ELSE -e.amount END), 0) AS ledger_sum FROM account a"
                                + " LEFT JOIN ledger_entry e ON e.account_id = a.id"
                                + " GROUP BY a.id, a.balance"
                                + " HAVING a.balance <> COALESCE(SUM(CASE e.direction WHEN 'C' THEN"
                                + " e.amount ELSE -e.amount END), 0)")
                .query((rs, n) ->
                        new Mismatch(
                                rs.getObject("id", UUID.class),
                                rs.getBigDecimal("balance"),
                                rs.getBigDecimal("ledger_sum")))
                .list();
    }
}
