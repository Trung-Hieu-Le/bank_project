package vn.mini.bank.account.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Cổng lưu trữ của use case mở tài khoản (DD open-account §5.3). Gọi trong transaction. */
public interface AccountOpenRepository {

    /** Bản ghi idempotency còn hiệu lực → id tài khoản; hết hạn thì xóa và trả rỗng. */
    Optional<UUID> findRequest(UUID principalId, String key, Instant now);

    /** Khóa dòng người dùng ({@code FOR NO KEY UPDATE}, DD D2). {@code false} = không tồn tại. */
    boolean lockUser(UUID userId);

    int countActive(UUID ownerId);

    /** {@code false} nếu số tài khoản đã tồn tại (không ném lỗi, transaction vẫn dùng được). */
    boolean insertAccount(UUID id, UUID ownerId, String accountNumber);

    void saveRequest(UUID principalId, String key, UUID accountId, Instant expiresAt);

    Optional<AccountRow> findAccount(UUID id);

    /** {@code SET LOCAL lock_timeout}. */
    void setLockTimeoutMs(int ms);
}
