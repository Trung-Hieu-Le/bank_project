package vn.mini.bank.iam.infra;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.mini.bank.iam.domain.AttemptResult;
import vn.mini.bank.iam.domain.RotateResult;
import vn.mini.bank.iam.domain.SessionStore;

/**
 * Cài đặt trong bộ nhớ, chỉ cho profile {@code demo}/test (ADR-0005): mất phiên khi khởi động lại,
 * không chia sẻ giữa các instance. Cùng hợp đồng với {@link RedisSessionStore}; thời gian tính bằng
 * {@link Clock} để test được. Một khóa duy nhất bảo vệ mọi thao tác nên mỗi thao tác là nguyên tử.
 */
public final class InMemorySessionStore implements SessionStore {

    private enum State {
        ACTIVE,
        ROTATED
    }

    private record Session(UUID userId, State state, Instant expiresAt) {}

    /** {@code expiresAt == null} mô phỏng khóa mất TTL (PTTL ≤ 0 của Redis). */
    private static final class Counter {
        int count;
        Instant expiresAt;
    }

    private final Clock clock;
    private final Object lock = new Object();
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<UUID, Set<String>> userSessions = new HashMap<>();
    private final Map<String, Counter> counters = new HashMap<>();

    public InMemorySessionStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void createSession(String tokenHash, UUID userId, Duration ttl) {
        synchronized (lock) {
            sessions.put(tokenHash, new Session(userId, State.ACTIVE, clock.instant().plus(ttl)));
            userSessions.computeIfAbsent(userId, k -> new HashSet<>()).add(tokenHash);
        }
    }

    @Override
    public RotateResult rotate(String oldHash, String newHash, Duration ttl) {
        synchronized (lock) {
            Instant now = clock.instant();
            Session old = sessions.get(oldHash);
            if (old == null || !old.expiresAt().isAfter(now)) {
                sessions.remove(oldHash);
                return new RotateResult.NotFound();
            }
            if (old.state() == State.ROTATED) {
                removeAllOf(old.userId());
                return new RotateResult.Reused(old.userId());
            }
            // Token cũ giữ hạn gốc để còn bắt được việc dùng lại.
            sessions.put(oldHash, new Session(old.userId(), State.ROTATED, old.expiresAt()));
            sessions.put(newHash, new Session(old.userId(), State.ACTIVE, now.plus(ttl)));
            userSessions.computeIfAbsent(old.userId(), k -> new HashSet<>()).add(newHash);
            return new RotateResult.Ok(old.userId());
        }
    }

    @Override
    public RotateResult revoke(String tokenHash) {
        synchronized (lock) {
            Session s = sessions.get(tokenHash);
            if (s == null || !s.expiresAt().isAfter(clock.instant())) {
                sessions.remove(tokenHash);
                return new RotateResult.NotFound();
            }
            if (s.state() == State.ROTATED) {
                removeAllOf(s.userId());
                return new RotateResult.Reused(s.userId());
            }
            sessions.remove(tokenHash);
            Set<String> own = userSessions.get(s.userId());
            if (own != null) {
                own.remove(tokenHash);
            }
            return new RotateResult.Ok(s.userId());
        }
    }

    @Override
    public void revokeAll(UUID userId) {
        synchronized (lock) {
            removeAllOf(userId);
        }
    }

    @Override
    public AttemptResult acquireAttempt(
            String phoneKey, int max, Duration window, Duration lockDuration) {
        synchronized (lock) {
            Instant now = clock.instant();
            Counter c = counters.get(phoneKey);
            if (c != null && c.expiresAt != null && !c.expiresAt.isAfter(now)) {
                counters.remove(phoneKey); // hết hạn: coi như chưa có
                c = null;
            }
            if (c != null && c.count >= max) {
                if (c.expiresAt == null) { // mất TTL: đặt lại, vẫn coi là khóa (fail-closed)
                    c.expiresAt = now.plus(lockDuration);
                }
                return new AttemptResult.Locked(Duration.between(now, c.expiresAt));
            }
            if (c == null) {
                c = new Counter();
                counters.put(phoneKey, c);
            }
            c.count++;
            if (c.count == 1 || c.expiresAt == null) {
                c.expiresAt = now.plus(window);
            }
            if (c.count == max) {
                c.expiresAt = now.plus(lockDuration);
            }
            return new AttemptResult.Acquired(c.count);
        }
    }

    @Override
    public void clearFailures(String phoneKey) {
        synchronized (lock) {
            counters.remove(phoneKey);
        }
    }

    /** Chỉ cho test: mô phỏng khóa đếm mất TTL. */
    void forgetFailureTtl(String phoneKey) {
        synchronized (lock) {
            Counter c = counters.get(phoneKey);
            if (c != null) {
                c.expiresAt = null;
            }
        }
    }

    private void removeAllOf(UUID userId) {
        Set<String> hashes = userSessions.remove(userId);
        if (hashes != null) {
            hashes.forEach(sessions::remove);
        }
    }
}
