package vn.mini.bank.account;

import java.util.List;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/**
 * API công khai ghi số dư. Mọi method chạy trong transaction của người gọi ({@code MANDATORY}): gọi
 * ngoài transaction là lỗi lập trình. Thứ tự khóa bắt buộc nằm ở người gọi (DD §6.1).
 */
public interface AccountBalances {

    /**
     * Khóa 1–2 tài khoản bằng một câu {@code ORDER BY id FOR UPDATE}; trả theo thứ tự {@code id}.
     */
    List<LockedAccount> lockForUpdate(UUID a, UUID b);

    /** Trừ số dư; không đủ (trừ tài khoản hệ thống) → {@link InsufficientBalanceException}. */
    void debit(UUID accountId, Money amount);

    void credit(UUID accountId, Money amount);

    record LockedAccount(
            UUID id,
            UUID ownerId,
            boolean system,
            boolean active,
            String currency,
            Money balance) {}
}
