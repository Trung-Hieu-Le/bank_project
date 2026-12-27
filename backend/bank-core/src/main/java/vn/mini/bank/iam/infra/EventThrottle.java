package vn.mini.bank.iam.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tối đa một lần mỗi {@code window} cho mỗi khóa, trong tiến trình (DD iam §9.2). Khóa là tập đóng
 * (lý do token sai) nên bộ nhớ có giới hạn.
 */
final class EventThrottle {

    private final Clock clock;
    private final Duration window;
    private final ConcurrentHashMap<String, Instant> last = new ConcurrentHashMap<>();

    EventThrottle(Clock clock, Duration window) {
        this.clock = clock;
        this.window = window;
    }

    boolean tryAcquire(String key) {
        Instant now = clock.instant();
        boolean[] acquired = {false};
        last.compute(
                key,
                (k, previous) -> {
                    if (previous != null && now.isBefore(previous.plus(window))) {
                        return previous;
                    }
                    acquired[0] = true;
                    return now;
                });
        return acquired[0];
    }
}
