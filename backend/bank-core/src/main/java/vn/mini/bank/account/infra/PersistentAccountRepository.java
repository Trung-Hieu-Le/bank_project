package vn.mini.bank.account.infra;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.mini.bank.account.domain.AccountRepository;
import vn.mini.bank.account.domain.AccountRow;

/**
 * Đọc (tìm theo số/chủ, phân trang) qua Spring Data JPA; khóa và đổi số dư qua {@link JdbcClient}
 * SQL tay để giữ nguyên thứ tự khóa và điều kiện không âm (ADR-0002, ADR-0013).
 */
@Repository
class PersistentAccountRepository implements AccountRepository {

    private static final String COLUMNS =
            "id, owner_user_id, is_system, account_number, currency, status, balance";

    private final JdbcClient jdbc;
    private final AccountJpaRepository jpa;

    PersistentAccountRepository(JdbcClient jdbc, AccountJpaRepository jpa) {
        this.jdbc = jdbc;
        this.jpa = jpa;
    }

    private static AccountRow map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new AccountRow(
                rs.getObject("id", UUID.class),
                rs.getObject("owner_user_id", UUID.class),
                rs.getBoolean("is_system"),
                rs.getString("account_number"),
                rs.getString("currency").trim(),
                rs.getString("status"),
                rs.getBigDecimal("balance"));
    }

    @Override
    public Optional<AccountRow> findByNumber(String accountNumber) {
        return jpa.findByAccountNumber(accountNumber).map(AccountEntity::toRow);
    }

    @Override
    public Optional<AccountRow> findById(UUID id) {
        return jpa.findById(id).map(AccountEntity::toRow);
    }

    @Override
    public Optional<AccountRow> findOwned(UUID id, UUID ownerId) {
        return jpa.findByIdAndOwnerUserId(id, ownerId).map(AccountEntity::toRow);
    }

    @Override
    public boolean exists(UUID id) {
        return jpa.existsById(id);
    }

    @Override
    public List<AccountRow> listOwned(UUID ownerId) {
        return jdbc.sql(
                        "SELECT "
                                + COLUMNS
                                + " FROM account WHERE owner_user_id = :o AND NOT is_system"
                                + " ORDER BY created_at, id")
                .param("o", ownerId)
                .query(PersistentAccountRepository::map)
                .list();
    }

    @Override
    public List<AccountRow> pageAfter(UUID afterId, int limit) {
        var rows =
                afterId == null
                        ? jpa.findAllByOrderByIdAsc(Limit.of(limit))
                        : jpa.findByIdGreaterThanOrderByIdAsc(afterId, Limit.of(limit));
        return rows.stream().map(AccountEntity::toRow).toList();
    }

    @Override
    public List<AccountRow> lockForUpdate(UUID a, UUID b) {
        return jdbc.sql(
                        "SELECT "
                                + COLUMNS
                                + " FROM account WHERE id IN (:a, :b) ORDER BY id FOR UPDATE")
                .param("a", a)
                .param("b", b)
                .query(PersistentAccountRepository::map)
                .list();
    }

    @Override
    public int debit(UUID id, BigDecimal amount) {
        return jdbc.sql(
                        "UPDATE account SET balance = balance - :amt, updated_at = now()"
                                + " WHERE id = :id AND (is_system OR balance >= :amt)")
                .param("id", id)
                .param("amt", amount)
                .update();
    }

    @Override
    public int credit(UUID id, BigDecimal amount) {
        return jdbc.sql(
                        "UPDATE account SET balance = balance + :amt, updated_at = now() WHERE id = :id")
                .param("id", id)
                .param("amt", amount)
                .update();
    }
}
