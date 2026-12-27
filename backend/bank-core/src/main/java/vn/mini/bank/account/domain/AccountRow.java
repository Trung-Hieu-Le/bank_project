package vn.mini.bank.account.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** Dòng bảng {@code account} (đọc). {@code ownerId} null khi là tài khoản hệ thống. */
public record AccountRow(
        UUID id,
        UUID ownerId,
        boolean system,
        String accountNumber,
        String currency,
        String status,
        BigDecimal balance) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
