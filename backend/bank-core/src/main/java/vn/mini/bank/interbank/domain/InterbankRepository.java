package vn.mini.bank.interbank.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InterbankRepository {

    Optional<InterbankTransfer> findByKey(UUID userId, String idempotencyKey);

    Optional<InterbankTransfer> findById(UUID id);

    Optional<InterbankTransfer> findByIdForUpdate(UUID id);

    /** Cả hai chiều, không lọc chủ: chỉ cho tra cứu {@code ADMIN}. */
    Optional<AdminTransferView> findForAdmin(UUID id);

    /** {@code false} nếu (người tạo, key) đã có: khi đó không được ghi gì thêm. */
    boolean insertIfAbsent(InterbankTransfer transfer, Instant nextQueryAt);

    /** Lệnh đến theo (ngân hàng gửi, mã giao dịch đối tác). */
    Optional<InboundTransfer> findInbound(String bankCode, String partnerTxnId);

    /**
     * Chèn lệnh đến ở trạng thái cuối. {@code false} nếu (ngân hàng gửi, mã giao dịch) đã có: khi
     * đó không được ghi gì thêm.
     */
    boolean insertInboundIfAbsent(InboundTransfer transfer);

    /** PENDING_OTP → PENDING; {@code false} nếu không còn PENDING_OTP. */
    boolean markPending(UUID id, LocalDate usageDate, Instant nextQueryAt);

    /** PENDING_OTP → FAILED; {@code false} nếu không còn PENDING_OTP. */
    boolean failPendingOtp(UUID id, String errorCode);

    /** PENDING → COMPLETED; {@code false} nếu không còn PENDING. */
    boolean markCompleted(UUID id, String partnerTxnId, Instant completedAt);

    /** PENDING → FAILED với {@code PARTNER_REJECTED}; {@code false} nếu không còn PENDING. */
    boolean markRejected(UUID id, String partnerTxnId);

    /**
     * Lệnh đi {@code PENDING} đến hạn truy vấn, kèm số lần đã truy vấn và correlationId của request
     * đã gửi lệnh (null với lệnh tạo trước V10).
     */
    record DueQuery(UUID id, int attempts, String correlationId) {}

    /** Khóa {@code SKIP LOCKED} các lệnh đến hạn truy vấn, chưa chuyển sang xử lý thủ công. */
    List<DueQuery> lockDueForQuery(Instant now, int limit);

    /** Ghi số lần truy vấn và hạn kế tiếp của lệnh còn {@code PENDING}. */
    void scheduleNextQuery(UUID id, int attempts, Instant nextQueryAt);

    /** Ngừng truy vấn tự động; lệnh vẫn {@code PENDING}, tiền không đổi. */
    void markManualReview(UUID id);

    /** Khóa {@code SKIP LOCKED} các lệnh chờ OTP đã hết hạn. */
    List<InterbankTransfer> lockExpiredOtp(Instant now, int limit);
}
