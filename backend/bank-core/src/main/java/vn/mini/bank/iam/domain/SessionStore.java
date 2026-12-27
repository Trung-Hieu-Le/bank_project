package vn.mini.bank.iam.domain;

import java.time.Duration;
import java.util.UUID;

/**
 * Cổng lưu phiên (refresh token) và bộ đếm đăng nhập sai (DD §5.4, §6.2, ADR-0005).
 *
 * <p>Mọi khóa chỉ nhận <b>băm</b> (SHA-256 hex) do người gọi tính, không bao giờ nhận token hay SĐT
 * rõ. Mọi lỗi hạ tầng phải ném {@link SessionStoreUnavailableException} (fail-closed, NFR-03).
 */
public interface SessionStore {

    /** Lưu một phiên mới ở trạng thái ACTIVE. */
    void createSession(String tokenHash, UUID userId, Duration ttl);

    /**
     * Xoay vòng nguyên tử: token cũ ACTIVE → ROTATED và tạo token mới ACTIVE; token cũ đã ROTATED →
     * thu hồi mọi phiên của chủ token; không có hoặc hết hạn → NOT_FOUND. Hai lời gọi cùng token cũ
     * không thể cùng thắng.
     */
    RotateResult rotate(String oldHash, String newHash, Duration ttl);

    /**
     * Thu hồi một phiên theo băm token (logout). ACTIVE → xóa token đó, trả {@code Ok}; đã ROTATED
     * → thu hồi mọi phiên của chủ token, trả {@code Reused}; không có → {@code NotFound}.
     */
    RotateResult revoke(String tokenHash);

    /** Thu hồi mọi phiên của người dùng. */
    void revokeAll(UUID userId);

    /**
     * Đặt chỗ một lần thử đăng nhập <b>trước</b> khi kiểm mật khẩu (nguyên tử). Đang khóa → {@link
     * AttemptResult.Locked} (không tăng bộ đếm, không kéo dài khóa). Nếu {@code count == max} của
     * kết quả {@link AttemptResult.Acquired} thì lần này là lần cuối: sai là khóa {@code lock}.
     */
    AttemptResult acquireAttempt(String phoneKey, int max, Duration window, Duration lock);

    /** Xóa bộ đếm sau khi đăng nhập đúng. */
    void clearFailures(String phoneKey);
}
