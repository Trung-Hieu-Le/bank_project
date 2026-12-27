package vn.mini.bank.account.infra;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.account.domain.OpenRateLimiter;

/** Cài đặt bộ nhớ cho demo/test (không chia sẻ giữa instance). */
final class InMemoryOpenRateLimiter implements OpenRateLimiter {

    private record Counter(long window, int count) {}

    private final ConcurrentHashMap<UUID, Counter> counters = new ConcurrentHashMap<>();
    private final int limitPerHour;
    private final Clock clock;

    InMemoryOpenRateLimiter(int limitPerHour, Clock clock) {
        this.limitPerHour = limitPerHour;
        this.clock = clock;
    }

    @Override
    public void acquire(UUID userId) {
        long now = clock.instant().getEpochSecond();
        long window = now / OpenRateLimiter.WINDOW_SECONDS;
        Counter c =
                counters.merge(
                        userId,
                        new Counter(window, 1),
                        (old, fresh) ->
                                old.window() == window
                                        ? new Counter(window, old.count() + 1)
                                        : fresh);
        if (c.count() > limitPerHour) {
            long retry = (window + 1) * OpenRateLimiter.WINDOW_SECONDS - now;
            throw new AccountException(AccountErrorCode.RATE_LIMITED, Math.max(1, retry));
        }
    }
}
