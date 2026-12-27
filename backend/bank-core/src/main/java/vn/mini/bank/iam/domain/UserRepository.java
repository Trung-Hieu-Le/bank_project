package vn.mini.bank.iam.domain;

/** Cổng lưu người dùng (cài đặt ở {@code infra}). */
public interface UserRepository {

    /**
     * Thêm người dùng. Trùng SĐT → {@link IamException} {@code PHONE_ALREADY_REGISTERED} (dựa vào
     * ràng buộc UNIQUE của DB, không kiểm-rồi-ghi nên không có race).
     */
    void insert(UserAccount user);

    /**
     * Đặt băm mật khẩu mới chỉ khi băm hiện tại vẫn là {@code expectedHash}; {@code false} nếu
     * không dòng nào khớp (đã đổi ở nơi khác).
     */
    boolean updatePasswordHash(
            java.util.UUID id, String expectedHash, String newHash, java.time.Instant at);

    /** Tìm theo id (refresh đọc lại role và trạng thái). */
    java.util.Optional<UserAccount> findById(java.util.UUID id);

    /** Tìm theo SĐT đã chuẩn hóa E.164. */
    java.util.Optional<UserAccount> findByPhone(String phoneE164);
}
