package vn.mini.bank.transfer.infra;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mini.bank.common.idempotency.IdempotencyStore;

/**
 * PostgreSQL (ADR-0003). Mọi câu có điều kiện {@code attempt_id}/trạng thái để không ghi đè nhầm.
 */
@Repository
class JdbcIdempotencyStore implements IdempotencyStore {

    private static final String COLUMNS =
            "principal_id, idempotency_key, request_hash, state, http_status, response_body,"
                    + " attempt_id, transfer_ref, created_at, expires_at";

    private final JdbcClient jdbc;

    JdbcIdempotencyStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Record map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        int status = rs.getInt("http_status");
        Integer httpStatus = rs.wasNull() ? null : status;
        return new Record(
                rs.getObject("principal_id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getString("request_hash").trim(),
                State.valueOf(rs.getString("state")),
                httpStatus,
                rs.getString("response_body"),
                rs.getObject("attempt_id", UUID.class),
                rs.getObject("transfer_ref", UUID.class),
                rs.getObject("created_at", java.time.OffsetDateTime.class).toInstant(),
                rs.getObject("expires_at", java.time.OffsetDateTime.class).toInstant());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Record> find(UUID principalId, String key) {
        return jdbc.sql(
                        "SELECT "
                                + COLUMNS
                                + " FROM idempotency_record"
                                + " WHERE principal_id = :p AND idempotency_key = :k")
                .param("p", principalId)
                .param("k", key)
                .query(JdbcIdempotencyStore::map)
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean reserve(
            UUID principalId, String key, String requestHash, UUID attemptId, Duration ttl) {
        Instant now = Instant.now();
        // Ghi đè chỉ khi bản ghi cũ là DONE và đã hết hạn; còn lại giữ nguyên (0 dòng).
        return jdbc.sql(
                                "INSERT INTO idempotency_record (principal_id, idempotency_key,"
                                        + " request_hash, state, attempt_id, created_at, expires_at)"
                                        + " VALUES (:p, :k, :h, 'IN_PROGRESS', :a, :now, :exp)"
                                        + " ON CONFLICT (principal_id, idempotency_key) DO UPDATE SET"
                                        + " request_hash = EXCLUDED.request_hash,"
                                        + " state = 'IN_PROGRESS', http_status = NULL,"
                                        + " response_body = NULL, attempt_id = EXCLUDED.attempt_id,"
                                        + " transfer_ref = NULL, created_at = EXCLUDED.created_at,"
                                        + " expires_at = EXCLUDED.expires_at"
                                        + " WHERE idempotency_record.state = 'DONE'"
                                        + " AND idempotency_record.expires_at < EXCLUDED.created_at")
                        .param("p", principalId)
                        .param("k", key)
                        .param("h", requestHash)
                        .param("a", attemptId)
                        .param("now", Timestamp.from(now))
                        .param("exp", Timestamp.from(now.plus(ttl)))
                        .update()
                == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean attachTransfer(UUID principalId, String key, UUID attemptId, UUID transferRef) {
        return jdbc.sql(
                                "UPDATE idempotency_record SET transfer_ref = :ref"
                                        + " WHERE principal_id = :p AND idempotency_key = :k"
                                        + " AND attempt_id = :a AND state = 'IN_PROGRESS'"
                                        + " AND transfer_ref IS NULL")
                        .param("ref", transferRef)
                        .param("p", principalId)
                        .param("k", key)
                        .param("a", attemptId)
                        .update()
                == 1;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean complete(
            UUID principalId, String key, UUID attemptId, int httpStatus, String responseBody) {
        return jdbc.sql(
                                "UPDATE idempotency_record SET state = 'DONE', http_status = :s,"
                                        + " response_body = :b"
                                        + " WHERE principal_id = :p AND idempotency_key = :k"
                                        + " AND attempt_id = :a AND state = 'IN_PROGRESS'")
                        .param("s", httpStatus)
                        .param("b", responseBody)
                        .param("p", principalId)
                        .param("k", key)
                        .param("a", attemptId)
                        .update()
                == 1;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean releaseIfUnattached(UUID principalId, String key, UUID attemptId) {
        return jdbc.sql(
                                "DELETE FROM idempotency_record"
                                        + " WHERE principal_id = :p AND idempotency_key = :k"
                                        + " AND attempt_id = :a AND state = 'IN_PROGRESS'"
                                        + " AND transfer_ref IS NULL")
                        .param("p", principalId)
                        .param("k", key)
                        .param("a", attemptId)
                        .update()
                == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Record> lockStale(Duration stale, int limit) {
        return jdbc.sql(
                        "SELECT "
                                + COLUMNS
                                + " FROM idempotency_record WHERE state = 'IN_PROGRESS'"
                                + " AND created_at < :cutoff ORDER BY created_at LIMIT :limit"
                                + " FOR UPDATE SKIP LOCKED")
                .param("cutoff", Timestamp.from(Instant.now().minus(stale)))
                .param("limit", limit)
                .query(JdbcIdempotencyStore::map)
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean completeStale(
            UUID principalId, String key, int httpStatus, String responseBody) {
        return jdbc.sql(
                                "UPDATE idempotency_record SET state = 'DONE', http_status = :s,"
                                        + " response_body = :b"
                                        + " WHERE principal_id = :p AND idempotency_key = :k"
                                        + " AND state = 'IN_PROGRESS' AND transfer_ref IS NOT NULL")
                        .param("s", httpStatus)
                        .param("b", responseBody)
                        .param("p", principalId)
                        .param("k", key)
                        .update()
                == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean deleteStaleUnattached(UUID principalId, String key) {
        return jdbc.sql(
                                "DELETE FROM idempotency_record"
                                        + " WHERE principal_id = :p AND idempotency_key = :k"
                                        + " AND state = 'IN_PROGRESS' AND transfer_ref IS NULL")
                        .param("p", principalId)
                        .param("k", key)
                        .update()
                == 1;
    }

    @Override
    @Transactional
    public int deleteExpiredDone(int batch) {
        return jdbc.sql(
                        "DELETE FROM idempotency_record WHERE ctid IN (SELECT ctid FROM"
                                + " idempotency_record WHERE state = 'DONE' AND expires_at < now()"
                                + " LIMIT :batch)")
                .param("batch", batch)
                .update();
    }
}
