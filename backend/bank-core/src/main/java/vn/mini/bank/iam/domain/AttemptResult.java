package vn.mini.bank.iam.domain;

import java.time.Duration;

/** Kết quả {@link SessionStore#acquireAttempt}. */
public sealed interface AttemptResult {

    /** Đã đặt chỗ; {@code count} là số lần thử tính cả lần này. */
    record Acquired(int count) implements AttemptResult {}

    /** Đang khóa, còn {@code remaining} (luôn &gt; 0). */
    record Locked(Duration remaining) implements AttemptResult {}
}
