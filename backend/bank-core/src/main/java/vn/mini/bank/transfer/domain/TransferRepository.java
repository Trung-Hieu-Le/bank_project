package vn.mini.bank.transfer.domain;

import java.util.Optional;
import java.util.UUID;

public interface TransferRepository {

    void insert(Transfer transfer);

    Optional<Transfer> findById(UUID id);

    /** Đã có lệnh hệ thống (seed) COMPLETED vào tài khoản này chưa. */
    boolean existsSystemTransferTo(UUID accountId);

    /** Tài khoản đích của lệnh hệ thống (seed) COMPLETED đầu tiên, nếu có. */
    Optional<UUID> firstSystemTransferDestination();

    /** Chỉ lệnh do {@code userId} tạo; khác chủ hoặc không có → rỗng (không phân biệt). */
    Optional<Transfer> findByIdAndInitiator(UUID id, UUID userId);

    /** Khóa dòng ({@code FOR UPDATE}) để xác nhận/hủy; thứ tự khóa: transfer đi trước tiền. */
    Optional<Transfer> findByIdForUpdate(UUID id);

    /** {@code PENDING_OTP} → {@code COMPLETED}, gắn tài khoản đích; false nếu không còn pending. */
    boolean markCompleted(UUID id, UUID destinationAccountId, java.time.Instant at);

    /** {@code PENDING_OTP} → {@code FAILED}; false nếu không còn pending. */
    boolean markFailed(UUID id, String errorCode);

    /** Lệnh {@code PENDING_OTP} quá hạn OTP, khóa {@code SKIP LOCKED} theo lô. */
    java.util.List<Transfer> lockExpiredPending(java.time.Instant now, int limit);
}
