package vn.mini.bank.interbank.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Một điểm lệch. {@code key} nhận ra cùng một điểm lệch giữa các lần chạy; {@code detail} không
 * chứa số tài khoản hay nội dung lệnh.
 */
public record ReconciliationItem(
        Type type, String key, UUID transferRef, String detail, Instant foundAt) {

    public enum Type {
        MISSING_AT_PARTNER,
        MISSING_AT_BANK,
        AMOUNT_MISMATCH,
        STATUS_MISMATCH,
        CLEARING_BALANCE
    }
}
