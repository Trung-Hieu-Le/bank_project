package vn.mini.bank.transfer.infra;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferRepository;
import vn.mini.bank.transfer.domain.TransferStatus;

@Repository
class JdbcTransferRepository implements TransferRepository {

    private static final String COLUMNS =
            "id, initiator_user_id, source_account_id, destination_account_id, destination_number,"
                    + " amount, currency, note, status, error_code, otp_expires_at, created_at,"
                    + " completed_at";

    private final JdbcClient jdbc;

    JdbcTransferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static Transfer map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Transfer(
                rs.getObject("id", UUID.class),
                rs.getObject("initiator_user_id", UUID.class),
                rs.getObject("source_account_id", UUID.class),
                rs.getObject("destination_account_id", UUID.class),
                rs.getString("destination_number"),
                Money.of(
                        rs.getBigDecimal("amount").toPlainString(),
                        rs.getString("currency").trim()),
                rs.getString("note"),
                TransferStatus.valueOf(rs.getString("status")),
                rs.getString("error_code"),
                instant(rs, "otp_expires_at"),
                instant(rs, "created_at"),
                instant(rs, "completed_at"));
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    @Override
    public void insert(Transfer t) {
        jdbc.sql(
                        "INSERT INTO transfer (id, initiator_user_id, source_account_id,"
                                + " destination_account_id, destination_number, amount, currency, note,"
                                + " status, error_code, otp_expires_at, created_at, completed_at)"
                                + " VALUES (:id, :init, :src, :dst, :num, :amt, :cur, :note, :status,"
                                + " :err, :otp, :created, :completed)")
                .param("id", t.id())
                .param("init", t.initiatorUserId())
                .param("src", t.sourceAccountId())
                .param("dst", t.destinationAccountId())
                .param("num", t.destinationNumber())
                .param("amt", t.amount().amount())
                .param("cur", t.amount().currency().getCurrencyCode())
                .param("note", t.note())
                .param("status", t.status().name())
                .param("err", t.errorCode())
                .param("otp", ts(t.otpExpiresAt()))
                .param("created", ts(t.createdAt()))
                .param("completed", ts(t.completedAt()))
                .update();
    }

    @Override
    public Optional<Transfer> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM transfer WHERE id = :id")
                .param("id", id)
                .query(JdbcTransferRepository::map)
                .optional();
    }

    @Override
    public Optional<UUID> firstSystemTransferDestination() {
        return jdbc.sql(
                        "SELECT destination_account_id FROM transfer WHERE initiator_user_id IS"
                                + " NULL AND status = 'COMPLETED' ORDER BY created_at LIMIT 1")
                .query(UUID.class)
                .optional();
    }

    @Override
    public boolean existsSystemTransferTo(UUID accountId) {
        return jdbc.sql(
                        "SELECT EXISTS (SELECT 1 FROM transfer WHERE initiator_user_id IS NULL"
                                + " AND status = 'COMPLETED' AND destination_account_id = :a)")
                .param("a", accountId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public Optional<Transfer> findByIdAndInitiator(UUID id, UUID userId) {
        return jdbc.sql(
                        "SELECT "
                                + COLUMNS
                                + " FROM transfer WHERE id = :id AND initiator_user_id = :u")
                .param("id", id)
                .param("u", userId)
                .query(JdbcTransferRepository::map)
                .optional();
    }

    @Override
    public Optional<Transfer> findByIdForUpdate(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM transfer WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query(JdbcTransferRepository::map)
                .optional();
    }

    @Override
    public boolean markCompleted(UUID id, UUID destinationAccountId, Instant at) {
        return jdbc.sql(
                                "UPDATE transfer SET status = 'COMPLETED', completed_at = :at,"
                                        + " destination_account_id = :dst"
                                        + " WHERE id = :id AND status = 'PENDING_OTP'")
                        .param("at", ts(at))
                        .param("dst", destinationAccountId)
                        .param("id", id)
                        .update()
                == 1;
    }

    @Override
    public boolean markFailed(UUID id, String errorCode) {
        return jdbc.sql(
                                "UPDATE transfer SET status = 'FAILED', error_code = :c"
                                        + " WHERE id = :id AND status = 'PENDING_OTP'")
                        .param("c", errorCode)
                        .param("id", id)
                        .update()
                == 1;
    }

    @Override
    public java.util.List<Transfer> lockExpiredPending(Instant now, int limit) {
        return jdbc.sql(
                        "SELECT "
                                + COLUMNS
                                + " FROM transfer WHERE status = 'PENDING_OTP'"
                                + " AND otp_expires_at < :now ORDER BY otp_expires_at"
                                + " LIMIT :n FOR UPDATE SKIP LOCKED")
                .param("now", ts(now))
                .param("n", limit)
                .query(JdbcTransferRepository::map)
                .list();
    }
}
