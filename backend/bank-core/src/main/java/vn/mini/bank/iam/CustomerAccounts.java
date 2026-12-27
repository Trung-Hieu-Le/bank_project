package vn.mini.bank.iam;

import java.util.Optional;
import java.util.UUID;

/**
 * API công khai để module khác tra và tạo khách hàng (hiện chỉ {@code demo} dùng). Theo đúng quy
 * tắc của đăng ký thường: chuẩn hóa SĐT, chính sách mật khẩu, vai trò {@code CUSTOMER}, audit.
 */
public interface CustomerAccounts {

    /** {@code customer} = vai trò {@code CUSTOMER}. */
    record Summary(UUID id, boolean customer, boolean active, String displayName) {}

    /**
     * @throws IllegalArgumentException SĐT không hợp lệ.
     */
    Optional<Summary> findByPhone(String phone);

    /** Hai cách viết của cùng một SĐT hợp lệ. */
    boolean samePhone(String first, String second);

    /** {@code false} nếu không có người dùng ở SĐT này hoặc sai mật khẩu. */
    boolean passwordMatches(String phone, String password);

    /**
     * @throws IllegalArgumentException SĐT hoặc mật khẩu không hợp lệ (thông báo không chứa giá
     *     trị).
     */
    UUID register(String phone, String password, String displayName);
}
