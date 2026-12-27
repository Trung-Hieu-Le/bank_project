package vn.mini.bank.transfer.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import vn.mini.bank.transfer.application.OtpSettings;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;

/** Cài đặt bộ nhớ cho demo/test (không chia sẻ giữa instance, mất khi khởi động lại). */
final class InMemoryTransferStores {

    private InMemoryTransferStores() {}

    private record Counter(long count, Instant expiresAt) {}

    static final class Guard implements TransferGuard {
        private final ConcurrentHashMap<String, Counter> counters = new ConcurrentHashMap<>();
        private final OtpSettings settings;
        private final Clock clock;

        Guard(OtpSettings settings, Clock clock) {
            this.settings = settings;
            this.clock = clock;
        }

        private Counter bump(String key, Duration ttl) {
            Instant now = clock.instant();
            return counters.compute(
                    key,
                    (k, c) ->
                            c == null || !c.expiresAt().isAfter(now)
                                    ? new Counter(1, now.plus(ttl))
                                    : new Counter(c.count() + 1, c.expiresAt()));
        }

        private long retry(Counter c) {
            return Math.max(1, Duration.between(clock.instant(), c.expiresAt()).toSeconds() + 1);
        }

        @Override
        public void checkNotLocked(UUID userId) {
            Counter c = counters.get("f:" + userId);
            if (c != null
                    && c.expiresAt().isAfter(clock.instant())
                    && c.count() >= settings.maxFails()) {
                throw new TransferException(TransferErrorCode.TRANSFER_LOCKED, retry(c));
            }
        }

        @Override
        public void acquireRateSlot(UUID userId) {
            long minute = clock.instant().getEpochSecond() / 60;
            Counter c = bump("r:" + userId + ":" + minute, Duration.ofSeconds(60));
            if (c.count() > settings.rateLimitPerMinute()) {
                throw new TransferException(TransferErrorCode.RATE_LIMITED, retry(c));
            }
        }

        @Override
        public synchronized int acquireOtpAttempt(UUID userId) {
            checkNotLocked(userId);
            return (int) bump("f:" + userId, settings.lock()).count();
        }

        @Override
        public void clearOtpFailures(UUID userId) {
            counters.remove("f:" + userId);
        }
    }

    static final class Otps implements OtpStore {
        private record Entry(String hmac, Instant expiresAt) {}

        private final ConcurrentHashMap<UUID, Entry> map = new ConcurrentHashMap<>();
        private final Clock clock;

        Otps(Clock clock) {
            this.clock = clock;
        }

        @Override
        public void put(UUID ref, String hmac, Duration ttl) {
            map.put(ref, new Entry(hmac, clock.instant().plus(ttl)));
        }

        @Override
        public Optional<String> get(UUID ref) {
            Entry e = map.get(ref);
            return e == null || !e.expiresAt().isAfter(clock.instant())
                    ? Optional.empty()
                    : Optional.of(e.hmac());
        }

        @Override
        public void delete(UUID ref) {
            map.remove(ref);
        }
    }
}
