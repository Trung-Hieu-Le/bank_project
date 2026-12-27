package vn.mini.bank.account.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cho tối đa một bản audit mỗi phút cho mỗi người dùng (audit C-07). Giữ trong bộ nhớ của từng tiến
 * trình: chạy nhiều instance thì giới hạn tính theo instance.
 */
final class DenialAuditThrottle {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int PRUNE_ABOVE = 10_000;

    private final ConcurrentHashMap<UUID, Instant> last = new ConcurrentHashMap<>();
    private final Clock clock;

    DenialAuditThrottle(Clock clock) {
        this.clock = clock;
    }

    boolean tryAcquire(UUID userId) {
        Instant now = clock.instant();
        Instant expired = now.minus(WINDOW);
        if (last.size() > PRUNE_ABOVE) {
            last.values().removeIf(at -> !at.isAfter(expired));
        }
        AtomicBoolean acquired = new AtomicBoolean();
        last.compute(
                userId,
                (id, at) -> {
                    if (at != null && at.isAfter(expired)) {
                        return at;
                    }
                    acquired.set(true);
                    return now;
                });
        return acquired.get();
    }
}
