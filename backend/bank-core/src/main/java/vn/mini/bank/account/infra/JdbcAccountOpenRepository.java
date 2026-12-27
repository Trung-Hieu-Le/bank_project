package vn.mini.bank.account.infra;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mini.bank.account.domain.AccountOpenRepository;
import vn.mini.bank.account.domain.AccountRow;

/** JdbcClient (ADR-0013). Mọi method chạy trong transaction của người gọi. */
@Repository
class JdbcAccountOpenRepository implements AccountOpenRepository {

    private final JdbcClient jdbc;

    JdbcAccountOpenRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UUID> findRequest(UUID principalId, String key, Instant now) {
        var row =
                jdbc.sql(
                                "SELECT account_id, expires_at FROM account_open_request"
                                        + " WHERE principal_id = :p AND idempotency_key = :k")
                        .param("p", principalId)
                        .param("k", key)
                        .query((rs, n) ->
                                new Object[] {
                                    rs.getObject("account_id", UUID.class),
                                    rs.getTimestamp("expires_at").toInstant()
                                })
                        .optional();
        if (row.isEmpty()) {
            return Optional.empty();
        }
        if (((Instant) row.get()[1]).isAfter(now)) {
            return Optional.of((UUID) row.get()[0]);
        }
        jdbc.sql(
                        "DELETE FROM account_open_request"
                                + " WHERE principal_id = :p AND idempotency_key = :k")
                .param("p", principalId)
                .param("k", key)
                .update();
        return Optional.empty();
    }

    @Override
    public boolean lockUser(UUID userId) {
        return jdbc.sql("SELECT id FROM app_user WHERE id = :id FOR NO KEY UPDATE")
                .param("id", userId)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    @Override
    public int countActive(UUID ownerId) {
        return jdbc.sql(
                        "SELECT count(*) FROM account"
                                + " WHERE owner_user_id = :o AND status = 'ACTIVE'")
                .param("o", ownerId)
                .query(Integer.class)
                .single();
    }

    @Override
    public boolean insertAccount(UUID id, UUID ownerId, String accountNumber) {
        return jdbc.sql(
                                "INSERT INTO account (id, owner_user_id, is_system, account_number,"
                                        + " currency, status, balance)"
                                        + " VALUES (:id, :o, false, :n, 'VND', 'ACTIVE', 0)"
                                        + " ON CONFLICT (account_number) DO NOTHING")
                        .param("id", id)
                        .param("o", ownerId)
                        .param("n", accountNumber)
                        .update()
                == 1;
    }

    @Override
    public void saveRequest(UUID principalId, String key, UUID accountId, Instant expiresAt) {
        jdbc.sql(
                        "INSERT INTO account_open_request"
                                + " (principal_id, idempotency_key, account_id, expires_at)"
                                + " VALUES (:p, :k, :a, :e)")
                .param("p", principalId)
                .param("k", key)
                .param("a", accountId)
                .param("e", java.sql.Timestamp.from(expiresAt))
                .update();
    }

    @Override
    public Optional<AccountRow> findAccount(UUID id) {
        return jdbc.sql(
                        "SELECT id, owner_user_id, is_system, account_number, currency, status,"
                                + " balance FROM account WHERE id = :id")
                .param("id", id)
                .query((rs, n) ->
                        new AccountRow(
                                rs.getObject("id", UUID.class),
                                rs.getObject("owner_user_id", UUID.class),
                                rs.getBoolean("is_system"),
                                rs.getString("account_number"),
                                rs.getString("currency").trim(),
                                rs.getString("status"),
                                rs.getBigDecimal("balance")))
                .optional();
    }

    @Override
    public void setLockTimeoutMs(int ms) {
        // ms là số nguyên đã kiểm >= 1 từ cấu hình, không phải chuỗi người dùng.
        jdbc.sql("SET LOCAL lock_timeout = " + ms).update();
    }
}
