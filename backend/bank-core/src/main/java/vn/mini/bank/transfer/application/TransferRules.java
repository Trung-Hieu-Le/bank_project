package vn.mini.bank.transfer.application;

import java.math.BigDecimal;
import java.util.UUID;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferLimits;

/**
 * Điều kiện nghiệp vụ của một lệnh, theo thứ tự DD §3.2 bước 7. Dùng chung cho kiểm sơ bộ (không
 * khóa, lệnh cần OTP) và kiểm quyết định dưới khóa để hai nơi không lệch nhau.
 */
final class TransferRules {

    record Party(UUID id, boolean system, boolean active, String currency) {}

    private TransferRules() {}

    /** {@code destination} null = không tra được số tài khoản đích. */
    static void check(
            TransferLimits limits,
            Party source,
            BigDecimal sourceBalance,
            Party destination,
            BigDecimal amount,
            BigDecimal usedToday,
            String currency) {
        if (!source.active()) {
            throw new TransferException(TransferErrorCode.SOURCE_ACCOUNT_INACTIVE);
        }
        if (amount.compareTo(BigDecimal.valueOf(limits.maxPerTransfer())) > 0) {
            throw new TransferException(TransferErrorCode.PER_TRANSFER_LIMIT_EXCEEDED);
        }
        if (!source.system() && sourceBalance.compareTo(amount) < 0) {
            throw new TransferException(TransferErrorCode.INSUFFICIENT_FUNDS);
        }
        if (usedToday.add(amount).compareTo(BigDecimal.valueOf(limits.maxPerDay())) > 0) {
            throw new TransferException(TransferErrorCode.DAILY_LIMIT_EXCEEDED);
        }
        if (destination == null || !destination.active() || destination.system()) {
            throw new TransferException(TransferErrorCode.DESTINATION_NOT_AVAILABLE);
        }
        if (destination.id().equals(source.id())) {
            throw new TransferException(TransferErrorCode.SAME_ACCOUNT);
        }
        if (!currency.equals(source.currency()) || !currency.equals(destination.currency())) {
            throw new TransferException(TransferErrorCode.CURRENCY_MISMATCH);
        }
    }
}
