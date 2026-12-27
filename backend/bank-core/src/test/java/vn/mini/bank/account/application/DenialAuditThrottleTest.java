package vn.mini.bank.account.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Audit C-07: tối đa một bản mỗi phút cho mỗi người dùng. */
class DenialAuditThrottleTest {

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private final MutableClock clock = new MutableClock();
    private final DenialAuditThrottle throttle = new DenialAuditThrottle(clock);

    @Test
    void allowsOnePerMinutePerUser() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThat(throttle.tryAcquire(a)).isTrue();
        assertThat(throttle.tryAcquire(b)).isTrue();
        clock.advance(Duration.ofSeconds(59));
        assertThat(throttle.tryAcquire(a)).isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(throttle.tryAcquire(a)).isTrue();
        assertThat(throttle.tryAcquire(a)).isFalse();
    }
}
