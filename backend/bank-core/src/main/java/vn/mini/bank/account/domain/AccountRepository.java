package vn.mini.bank.account.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository {

    Optional<AccountRow> findByNumber(String accountNumber);

    Optional<AccountRow> findById(UUID id);

    Optional<AccountRow> findOwned(UUID id, UUID ownerId);

    boolean exists(UUID id);

    /** Tài khoản của chủ (không hệ thống), theo {@code created_at}, {@code id}. */
    List<AccountRow> listOwned(UUID ownerId);

    List<AccountRow> pageAfter(UUID afterId, int limit);

    /** {@code SELECT … WHERE id IN (a, b) ORDER BY id FOR UPDATE}. */
    List<AccountRow> lockForUpdate(UUID a, UUID b);

    /**
     * @return số dòng cập nhật: 0 nếu số dư không đủ (tài khoản thường) hoặc không có tài khoản.
     */
    int debit(UUID id, BigDecimal amount);

    int credit(UUID id, BigDecimal amount);
}
