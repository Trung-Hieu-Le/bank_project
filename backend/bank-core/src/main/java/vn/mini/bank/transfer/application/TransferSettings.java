package vn.mini.bank.transfer.application;

import java.time.Duration;
import java.time.ZoneId;

/** Cài đặt thời gian cho use case; tách khỏi Spring để unit test dễ dàng. */
public record TransferSettings(
        Duration idempotencyTtl,
        Duration idempotencyStale,
        Duration txTimeout,
        Duration lockTimeout,
        ZoneId zone) {

    public static final ZoneId BANK_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
}
