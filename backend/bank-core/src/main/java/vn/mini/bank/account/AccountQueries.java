package vn.mini.bank.account;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/**
 * API công khai (chỉ đọc) của module account cho module khác (DD internal-transfer §1). Không khóa
 * dòng: kiểm tra ở đây chỉ để từ chối sớm, điều kiện được kiểm lại dưới khóa ở {@link
 * AccountBalances}.
 */
public interface AccountQueries {

    /**
     * Tra tài khoản theo số (đích). Tài khoản hệ thống cũng trả về, người gọi phải kiểm {@code
     * system}.
     */
    Optional<AccountSummary> findByNumber(String accountNumber);

    /**
     * Tra theo id, không kiểm chủ sở hữu: chỉ cho xử lý nội bộ (vd tạo thông báo từ sự kiện), không
     * dùng để trả cho client.
     */
    Optional<AccountSummary> findById(UUID accountId);

    /**
     * Tài khoản thuộc đúng {@code ownerId}; không phải chủ hoặc không tồn tại → rỗng (không phân
     * biệt).
     */
    Optional<AccountSummary> findOwned(UUID accountId, UUID ownerId);

    /**
     * Có tài khoản với id này không (bất kể chủ). Chỉ dùng để ghi audit truy cập chéo chủ sau khi
     * đã từ chối; câu trả lời cho client không được phụ thuộc vào kết quả.
     */
    boolean exists(UUID accountId);

    /** Tài khoản của {@code ownerId} (không bao giờ có tài khoản hệ thống), cũ nhất trước. */
    List<OwnedAccount> listOwned(UUID ownerId);

    /** Phân trang theo khóa cho job đối chiếu: các tài khoản có {@code id > afterId}, tăng dần. */
    List<AccountBalance> balances(UUID afterId, int limit);

    /**
     * Thông tin tối thiểu về một tài khoản; không lộ số dư. {@code ownerId} null với tài khoản hệ
     * thống.
     */
    record AccountSummary(
            UUID id,
            UUID ownerId,
            String accountNumber,
            boolean system,
            boolean active,
            String currency) {}

    /** Dùng cho màn hình của chủ tài khoản: có số dư. */
    record OwnedAccount(
            UUID id, String accountNumber, String currency, String status, Money balance) {}

    record AccountBalance(UUID id, boolean system, Money balance) {}
}
