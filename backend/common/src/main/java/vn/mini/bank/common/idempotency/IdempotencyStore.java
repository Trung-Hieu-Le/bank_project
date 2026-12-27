package vn.mini.bank.common.idempotency;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Hợp đồng lưu kết quả theo {@code (principal, Idempotency-Key)} (ADR-0003). Mỗi method ghi rõ
 * transaction nó cần; người gọi không bọc bằng transaction khác trừ khi ghi chú nói vậy.
 *
 * <p>Vòng đời: {@link #reserve} (commit riêng) → [{@link #attachTransfer} là câu đầu của
 * transaction tiền] → {@link #complete} (commit riêng). Lỗi tạm trước mọi ghi tiền: {@link
 * #releaseIfUnattached}.
 */
public interface IdempotencyStore {

    enum State {
        IN_PROGRESS,
        DONE
    }

    /** Một bản ghi; {@code transferRef} có nghĩa là transaction ghi lệnh đã được gắn (D9). */
    record Record(
            UUID principalId,
            String key,
            String requestHash,
            State state,
            Integer httpStatus,
            String responseBody,
            UUID attemptId,
            UUID transferRef,
            Instant createdAt,
            Instant expiresAt) {}

    /** Chỉ đọc. Không lọc theo hạn: bản ghi hết hạn chưa bị ghi đè vẫn trả về (F12a). */
    Optional<Record> find(UUID principalId, String key);

    /**
     * Đặt chỗ ({@code IN_PROGRESS}, transaction riêng, commit ngay). Ghi đè bản ghi {@code DONE} đã
     * hết hạn của cùng key. {@code false} = đã có bản ghi đang hiệu lực (người gọi quay lại {@link
     * #find}).
     */
    boolean reserve(UUID principalId, String key, String requestHash, UUID attemptId, Duration ttl);

    /**
     * Fence D9, bắt buộc có transaction của người gọi và phải là câu lệnh đầu tiên: gắn {@code
     * transferRef} khi bản ghi còn {@code IN_PROGRESS}, đúng {@code attemptId} và chưa gắn. {@code
     * false} = mất quyền (người gọi hủy transaction, ghi gì cũng không được).
     */
    boolean attachTransfer(UUID principalId, String key, UUID attemptId, UUID transferRef);

    /** Hoàn tất {@code DONE} kèm snapshot (transaction riêng); điều kiện đúng {@code attemptId}. */
    boolean complete(
            UUID principalId, String key, UUID attemptId, int httpStatus, String responseBody);

    /** Xóa bản ghi đặt chỗ chưa gắn lệnh (lỗi tạm trước mọi ghi tiền). Transaction riêng. */
    boolean releaseIfUnattached(UUID principalId, String key, UUID attemptId);

    // ---- Dành cho IdempotencyReaper; chạy trong transaction của reaper (MANDATORY) ----

    /** Khóa {@code IN_PROGRESS} treo bằng {@code FOR UPDATE SKIP LOCKED}. */
    List<Record> lockStale(Duration stale, int limit);

    /** Reaper hoàn tất theo trạng thái của lệnh đã gắn ref; không cần {@code attemptId}. */
    boolean completeStale(UUID principalId, String key, int httpStatus, String responseBody);

    /** Reaper xóa bản ghi treo chưa gắn lệnh; điều kiện {@code transfer_ref IS NULL}. */
    boolean deleteStaleUnattached(UUID principalId, String key);

    /** Dọn {@code DONE} đã hết hạn theo lô; trả số dòng đã xóa. */
    int deleteExpiredDone(int batch);
}
