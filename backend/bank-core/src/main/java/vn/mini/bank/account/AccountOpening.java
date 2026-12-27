package vn.mini.bank.account;

import java.util.UUID;

/**
 * API công khai mở tài khoản cho module khác; cùng quy tắc (giới hạn, idempotency, audit) với API
 * {@code POST /accounts}.
 */
public interface AccountOpening {

    /** Trả id tài khoản; gọi lại cùng {@code idempotencyKey} trả cùng tài khoản. */
    UUID openFor(UUID ownerId, String idempotencyKey);
}
