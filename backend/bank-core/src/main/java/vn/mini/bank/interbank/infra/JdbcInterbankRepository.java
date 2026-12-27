package vn.mini.bank.interbank.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.domain.AdminTransferView;
import vn.mini.bank.interbank.domain.InboundTransfer;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.domain.InterbankTransfer;
import vn.mini.bank.interbank.domain.InterbankTransfer.Status;

@Repository
@InterbankEnabled
class JdbcInterbankRepository implements InterbankRepository {

    private static final String SELECT =
            "SELECT id, status, initiator_user_id, account_id, bank_code, external_account,"
                    + " external_name, amount, note, idempotency_key, request_hash, error_code,"
                    + " usage_date, otp_expires_at, created_at, completed_at FROM interbank_transfer"
                    + " WHERE direction = 'OUTBOUND'";

    private final JdbcClient jdbc;

    JdbcInterbankRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<InterbankTransfer> findByKey(UUID userId, String idempotencyKey) {
        return jdbc.sql(SELECT + " AND initiator_user_id = :u AND idempotency_key = :k")
                .param("u", userId)
                .param("k", idempotencyKey)
                .query(JdbcInterbankRepository::map)
                .optional();
    }

    @Override
    public Optional<InterbankTransfer> findById(UUID id) {
        return jdbc.sql(SELECT + " AND id = :id")
                .param("id", id)
                .query(JdbcInterbankRepository::map)
                .optional();
    }

    @Override
    public Optional<InterbankTransfer> findByIdForUpdate(UUID id) {
        return jdbc.sql(SELECT + " AND id = :id FOR UPDATE")
                .param("id", id)
                .query(JdbcInterbankRepository::map)
                .optional();
    }

    @Override
    public Optional<AdminTransferView> findForAdmin(UUID id) {
        return jdbc.sql(
                        "SELECT id, direction, status, error_code, bank_code, external_account,"
                                + " external_name, amount, note, partner_txn_id, manual_review,"
                                + " query_attempts, created_at, completed_at FROM"
                                + " interbank_transfer WHERE id = :id")
                .param("id", id)
                .query((rs, row) ->
                        new AdminTransferView(
                                rs.getObject("id", UUID.class),
                                rs.getString("direction"),
                                rs.getString("status"),
                                rs.getString("error_code"),
                                rs.getString("bank_code"),
                                rs.getString("external_account"),
                                rs.getString("external_name"),
                                Money.vnd(rs.getBigDecimal("amount").longValueExact()),
                                rs.getString("note"),
                                rs.getString("partner_txn_id"),
                                rs.getBoolean("manual_review"),
                                rs.getInt("query_attempts"),
                                instant(rs, "created_at"),
                                instant(rs, "completed_at")))
                .optional();
    }

    @Override
    public boolean insertIfAbsent(InterbankTransfer t, Instant nextQueryAt) {
        return jdbc.sql(
                                "INSERT INTO interbank_transfer (id, direction, status,"
                                        + " initiator_user_id, account_id, bank_code,"
                                        + " external_account, external_name, amount, note,"
                                        + " idempotency_key, request_hash, error_code, usage_date,"
                                        + " otp_expires_at, next_query_at, created_at,"
                                        + " correlation_id) VALUES (:id,"
                                        + " 'OUTBOUND', :status, :user, :account, :bank, :ext,"
                                        + " :name, :amount, :note, :key, :hash, :error, :usage,"
                                        + " :otpExpires, :nextQuery, :created, :correlation) ON"
                                        + " CONFLICT"
                                        + " (initiator_user_id, idempotency_key) WHERE direction ="
                                        + " 'OUTBOUND' DO NOTHING")
                        .param("id", t.id())
                        .param("status", t.status().name())
                        .param("user", t.initiatorUserId())
                        .param("account", t.sourceAccountId())
                        .param("bank", t.bankCode())
                        .param("ext", t.externalAccount())
                        .param("name", t.externalName())
                        .param("amount", t.amount().amount())
                        .param("note", t.note())
                        .param("key", t.idempotencyKey())
                        .param("hash", t.requestHash())
                        .param("error", t.errorCode())
                        .param("usage", t.usageDate())
                        .param("otpExpires", utc(t.otpExpiresAt()))
                        .param("nextQuery", utc(nextQueryAt))
                        .param("created", utc(t.createdAt()))
                        .param("correlation", CorrelationIdFilter.current())
                        .update()
                == 1;
    }

    @Override
    public Optional<InboundTransfer> findInbound(String bankCode, String partnerTxnId) {
        return jdbc.sql(
                        "SELECT id, account_id, bank_code, partner_txn_id, external_account,"
                                + " external_name, amount, note, error_code, created_at FROM"
                                + " interbank_transfer WHERE direction = 'INBOUND' AND bank_code ="
                                + " :bank AND partner_txn_id = :txn")
                .param("bank", bankCode)
                .param("txn", partnerTxnId)
                .query((rs, row) ->
                        new InboundTransfer(
                                rs.getObject("id", UUID.class),
                                rs.getString("bank_code"),
                                rs.getString("partner_txn_id"),
                                rs.getObject("account_id", UUID.class),
                                rs.getString("external_account"),
                                rs.getString("external_name"),
                                Money.vnd(rs.getBigDecimal("amount").longValueExact()),
                                rs.getString("note"),
                                rs.getString("error_code"),
                                instant(rs, "created_at")))
                .optional();
    }

    @Override
    public boolean insertInboundIfAbsent(InboundTransfer t) {
        return jdbc.sql(
                                "INSERT INTO interbank_transfer (id, direction, status,"
                                        + " account_id, bank_code, partner_txn_id,"
                                        + " external_account, external_name, amount, note,"
                                        + " error_code, created_at, completed_at) VALUES (:id,"
                                        + " 'INBOUND', :status, :account, :bank, :txn, :ext,"
                                        + " :name, :amount, :note, :error, :created, :completed) ON"
                                        + " CONFLICT (bank_code, partner_txn_id) WHERE direction ="
                                        + " 'INBOUND' DO NOTHING")
                        .param("id", t.id())
                        .param("status", t.accepted() ? "COMPLETED" : "FAILED")
                        .param("account", t.accountId())
                        .param("bank", t.bankCode())
                        .param("txn", t.partnerTxnId())
                        .param("ext", t.accountNumber())
                        .param("name", t.senderName())
                        .param("amount", t.amount().amount())
                        .param("note", t.note())
                        .param("error", t.errorCode())
                        .param("created", utc(t.createdAt()))
                        .param("completed", t.accepted() ? utc(t.createdAt()) : null)
                        .update()
                == 1;
    }

    @Override
    public boolean markPending(UUID id, LocalDate usageDate, Instant nextQueryAt) {
        return jdbc.sql(
                                "UPDATE interbank_transfer SET status = 'PENDING', usage_date = :d,"
                                        + " next_query_at = :n, correlation_id = :c WHERE id = :id AND"
                                        + " status ="
                                        + " 'PENDING_OTP'")
                        .param("d", usageDate)
                        .param("n", utc(nextQueryAt))
                        .param("c", CorrelationIdFilter.current())
                        .param("id", id)
                        .update()
                == 1;
    }

    @Override
    public boolean failPendingOtp(UUID id, String errorCode) {
        return jdbc.sql(
                                "UPDATE interbank_transfer SET status = 'FAILED', error_code = :e"
                                        + " WHERE id = :id AND status = 'PENDING_OTP'")
                        .param("e", errorCode)
                        .param("id", id)
                        .update()
                == 1;
    }

    @Override
    public boolean markCompleted(UUID id, String partnerTxnId, Instant completedAt) {
        return jdbc.sql(
                                "UPDATE interbank_transfer SET status = 'COMPLETED', partner_txn_id"
                                        + " = :p, completed_at = :at WHERE id = :id AND status ="
                                        + " 'PENDING'")
                        .param("p", partnerTxnId)
                        .param("at", utc(completedAt))
                        .param("id", id)
                        .update()
                == 1;
    }

    @Override
    public boolean markRejected(UUID id, String partnerTxnId) {
        return jdbc.sql(
                                "UPDATE interbank_transfer SET status = 'FAILED', error_code ="
                                        + " 'PARTNER_REJECTED', partner_txn_id = :p WHERE id = :id"
                                        + " AND status = 'PENDING'")
                        .param("p", partnerTxnId)
                        .param("id", id)
                        .update()
                == 1;
    }

    @Override
    public List<DueQuery> lockDueForQuery(Instant now, int limit) {
        return jdbc.sql(
                        "SELECT id, query_attempts, correlation_id FROM interbank_transfer WHERE direction ="
                                + " 'OUTBOUND' AND status = 'PENDING' AND NOT manual_review AND"
                                + " next_query_at <= :now ORDER BY next_query_at LIMIT :limit FOR"
                                + " UPDATE SKIP LOCKED")
                .param("now", utc(now))
                .param("limit", limit)
                .query((rs, row) ->
                        new DueQuery(
                                rs.getObject("id", UUID.class),
                                rs.getInt("query_attempts"),
                                rs.getString("correlation_id")))
                .list();
    }

    @Override
    public void scheduleNextQuery(UUID id, int attempts, Instant nextQueryAt) {
        jdbc.sql(
                        "UPDATE interbank_transfer SET query_attempts = :a, next_query_at = :n"
                                + " WHERE id = :id AND status = 'PENDING'")
                .param("a", attempts)
                .param("n", utc(nextQueryAt))
                .param("id", id)
                .update();
    }

    @Override
    public void markManualReview(UUID id) {
        jdbc.sql(
                        "UPDATE interbank_transfer SET manual_review = true WHERE id = :id AND"
                                + " status = 'PENDING'")
                .param("id", id)
                .update();
    }

    @Override
    public List<InterbankTransfer> lockExpiredOtp(Instant now, int limit) {
        return jdbc.sql(
                        SELECT
                                + " AND status = 'PENDING_OTP' AND otp_expires_at <= :now ORDER BY"
                                + " otp_expires_at LIMIT :limit FOR UPDATE SKIP LOCKED")
                .param("now", utc(now))
                .param("limit", limit)
                .query(JdbcInterbankRepository::map)
                .list();
    }

    private static OffsetDateTime utc(Instant i) {
        return i == null ? null : i.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static InterbankTransfer map(ResultSet rs, int row) throws SQLException {
        return new InterbankTransfer(
                rs.getObject("id", UUID.class),
                Status.valueOf(rs.getString("status")),
                rs.getObject("initiator_user_id", UUID.class),
                rs.getObject("account_id", UUID.class),
                rs.getString("bank_code"),
                rs.getString("external_account"),
                rs.getString("external_name"),
                Money.vnd(rs.getBigDecimal("amount").longValueExact()),
                rs.getString("note"),
                rs.getString("idempotency_key"),
                rs.getString("request_hash"),
                rs.getString("error_code"),
                rs.getObject("usage_date", LocalDate.class),
                instant(rs, "otp_expires_at"),
                instant(rs, "created_at"),
                instant(rs, "completed_at"));
    }
}
