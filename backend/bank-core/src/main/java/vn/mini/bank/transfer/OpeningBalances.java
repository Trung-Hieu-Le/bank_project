package vn.mini.bank.transfer;

import java.util.Optional;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/**
 * Số dư mở (tiền tạo từ tài khoản {@code EQUITY}). Chỉ có bean khi {@code
 * transfer.seeder.enabled=true}.
 */
public interface OpeningBalances {

    /**
     * @return {@code true} nếu đã ghi; {@code false} nếu tài khoản đã được seed.
     */
    boolean seed(String accountNumber, Money amount);

    /** Tài khoản đầu tiên đã nhận số dư mở, nếu có. */
    Optional<UUID> firstSeededAccount();
}
