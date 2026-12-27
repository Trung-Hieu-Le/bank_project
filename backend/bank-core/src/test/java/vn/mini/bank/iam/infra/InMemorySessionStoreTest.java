package vn.mini.bank.iam.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import vn.mini.bank.iam.domain.SessionStore;

class InMemorySessionStoreTest extends SessionStoreContract {

    /** Đồng hồ giả chỉnh được. */
    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock();
    private final InMemorySessionStore store = new InMemorySessionStore(clock);

    @Override
    SessionStore store() {
        return store;
    }

    @Override
    void passTime(Duration d) {
        clock.advance(d);
    }

    @Override
    void loseFailureTtl(String phoneKey) {
        store.forgetFailureTtl(phoneKey);
    }
}
