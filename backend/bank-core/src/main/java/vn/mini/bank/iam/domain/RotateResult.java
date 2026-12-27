package vn.mini.bank.iam.domain;

import java.util.UUID;

/** Kết quả {@link SessionStore#rotate}. */
public sealed interface RotateResult {

    /** Xoay thành công; {@code userId} là chủ phiên. */
    record Ok(UUID userId) implements RotateResult {}

    /** Token không có hoặc đã hết hạn. */
    record NotFound() implements RotateResult {}

    /** Token đã xoay bị dùng lại: mọi phiên của {@code userId} đã bị thu hồi. */
    record Reused(UUID userId) implements RotateResult {}
}
