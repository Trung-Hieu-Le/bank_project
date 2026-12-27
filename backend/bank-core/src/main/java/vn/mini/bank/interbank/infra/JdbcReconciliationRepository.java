package vn.mini.bank.interbank.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mini.bank.interbank.domain.ReconciliationItem;
import vn.mini.bank.interbank.domain.ReconciliationRepository;

@Repository
@InterbankEnabled
class JdbcReconciliationRepository implements ReconciliationRepository {

    /** PostgreSQL giới hạn số tham số của một câu lệnh. */
    private static final int CHUNK = 1000;

    private static final String ORDER =
            "SELECT id, direction, status, error_code, bank_code, partner_txn_id, amount,"
                    + " manual_review, created_at FROM interbank_transfer";

    private final JdbcClient jdbc;

    JdbcReconciliationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Order> ordersCreatedFrom(Instant from) {
        return jdbc.sql(ORDER + " WHERE created_at >= :from")
                .param("from", utc(from))
                .query(JdbcReconciliationRepository::order)
                .list();
    }

    @Override
    public List<Order> ordersByIds(Collection<UUID> ids) {
        return chunked(
                ids,
                chunk ->
                        jdbc.sql(ORDER + " WHERE id IN (:ids)")
                                .param("ids", chunk)
                                .query(JdbcReconciliationRepository::order)
                                .list());
    }

    @Override
    public List<OpenRef> openRefs() {
        return jdbc.sql(
                        "SELECT i.item_key, i.transfer_id, t.created_at, i.statement_day,"
                                + " i.found_at FROM interbank_reconciliation_item i LEFT JOIN"
                                + " interbank_transfer t ON t.id = i.transfer_id WHERE i.resolved_at"
                                + " IS NULL AND i.type <> 'CLEARING_BALANCE'")
                .query((rs, row) -> {
                    var created = rs.getObject("created_at", OffsetDateTime.class);
                    return new OpenRef(
                            rs.getString("item_key"),
                            rs.getObject("transfer_id", UUID.class),
                            created == null ? null : created.toInstant(),
                            rs.getObject("statement_day", LocalDate.class),
                            rs.getObject("found_at", OffsetDateTime.class).toInstant());
                })
                .list();
    }

    @Override
    public Optional<LocalDate> compareFrom() {
        return jdbc.sql("SELECT compare_from FROM interbank_reconciliation_state")
                .query((rs, row) -> rs.getObject("compare_from", LocalDate.class))
                .optional();
    }

    @Override
    public void advanceCompareFrom(LocalDate day) {
        saveCompareFrom(day, "EXCLUDED.compare_from");
    }

    @Override
    public void holdCompareFrom(LocalDate day) {
        saveCompareFrom(day, "LEAST(s.compare_from, EXCLUDED.compare_from)");
    }

    private void saveCompareFrom(LocalDate day, String value) {
        jdbc.sql(
                        "INSERT INTO interbank_reconciliation_state AS s (id, compare_from) VALUES"
                                + " (TRUE, :day) ON CONFLICT (id) DO UPDATE SET compare_from = "
                                + value)
                .param("day", day)
                .update();
    }

    @Override
    public List<Order> outboundByIds(Collection<UUID> ids) {
        return chunked(
                ids,
                chunk ->
                        jdbc.sql(ORDER + " WHERE direction = 'OUTBOUND' AND id IN (:ids)")
                                .param("ids", chunk)
                                .query(JdbcReconciliationRepository::order)
                                .list());
    }

    @Override
    public List<Order> inboundByPartnerTxnIds(Collection<String> partnerTxnIds) {
        return chunked(
                partnerTxnIds,
                chunk ->
                        jdbc.sql(
                                        ORDER
                                                + " WHERE direction = 'INBOUND' AND partner_txn_id IN (:ids)")
                                .param("ids", chunk)
                                .query(JdbcReconciliationRepository::order)
                                .list());
    }

    @Override
    public Clearing clearing(UUID clearingAccountId) {
        return jdbc.sql(
                        "SELECT a.balance, (SELECT COALESCE(SUM(t.amount), 0) FROM"
                                + " interbank_transfer t WHERE t.direction = 'OUTBOUND' AND EXISTS"
                                + " (SELECT 1 FROM ledger_entry e WHERE e.interbank_transfer_id ="
                                + " t.id AND e.posting_kind = 'ORIGINAL') AND NOT EXISTS (SELECT 1"
                                + " FROM ledger_entry e WHERE e.interbank_transfer_id = t.id AND"
                                + " e.posting_kind = 'REVERSAL')) - (SELECT"
                                + " COALESCE(SUM(t.amount), 0) FROM interbank_transfer t WHERE"
                                + " t.direction = 'INBOUND' AND t.status = 'COMPLETED') AS expected"
                                + " FROM account a WHERE a.id = :id")
                .param("id", clearingAccountId)
                .query((rs, row) ->
                        new Clearing(rs.getBigDecimal("balance"), rs.getBigDecimal("expected")))
                .single();
    }

    @Override
    public Set<String> openKeys() {
        return new HashSet<>(
                jdbc.sql(
                                "SELECT item_key FROM interbank_reconciliation_item WHERE"
                                        + " resolved_at IS NULL")
                        .query(String.class)
                        .list());
    }

    @Override
    public boolean insertIfNew(ReconciliationItem item, LocalDate statementDay) {
        return jdbc.sql(
                                "INSERT INTO interbank_reconciliation_item (id, type, item_key,"
                                        + " transfer_id, detail, found_at, statement_day) VALUES (:id, :type,"
                                        + " :key, :transfer, :detail, :at, :day) ON CONFLICT (type,"
                                        + " item_key) WHERE resolved_at IS NULL DO NOTHING")
                        .param("id", UUID.randomUUID())
                        .param("type", item.type().name())
                        .param("key", item.key())
                        .param("transfer", item.transferRef())
                        .param("detail", item.detail())
                        .param("at", utc(item.foundAt()))
                        .param("day", statementDay, java.sql.Types.DATE)
                        .update()
                == 1;
    }

    @Override
    public void resolve(String key, ReconciliationItem.Type keep, Instant at) {
        jdbc.sql(
                        "UPDATE interbank_reconciliation_item SET resolved_at = :at WHERE item_key"
                                + " = :key AND resolved_at IS NULL AND type <> :keep")
                .param("at", utc(at))
                .param("key", key)
                .param("keep", keep == null ? "" : keep.name())
                .update();
    }

    @Override
    public List<ReconciliationItem> openItems(long offset, int limit) {
        return jdbc.sql(
                        "SELECT type, item_key, transfer_id, detail, found_at FROM"
                                + " interbank_reconciliation_item WHERE resolved_at IS NULL ORDER"
                                + " BY found_at DESC, id LIMIT :limit OFFSET :offset")
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, row) ->
                        new ReconciliationItem(
                                ReconciliationItem.Type.valueOf(rs.getString("type")),
                                rs.getString("item_key"),
                                rs.getObject("transfer_id", UUID.class),
                                rs.getString("detail"),
                                rs.getObject("found_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    private static <T> List<Order> chunked(
            Collection<T> values, Function<List<T>, List<Order>> query) {
        var all = List.copyOf(values);
        var found = new ArrayList<Order>();
        for (int i = 0; i < all.size(); i += CHUNK) {
            found.addAll(query.apply(all.subList(i, Math.min(all.size(), i + CHUNK))));
        }
        return found;
    }

    private static Order order(ResultSet rs, int row) throws SQLException {
        return new Order(
                rs.getObject("id", UUID.class),
                rs.getString("direction"),
                rs.getString("status"),
                rs.getString("error_code"),
                rs.getString("bank_code"),
                rs.getString("partner_txn_id"),
                rs.getBigDecimal("amount"),
                rs.getBoolean("manual_review"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    private static OffsetDateTime utc(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }
}
