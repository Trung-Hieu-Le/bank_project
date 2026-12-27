package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import vn.mini.bank.iam.domain.AttemptResult;
import vn.mini.bank.iam.domain.RotateResult;
import vn.mini.bank.iam.domain.SessionStore;

/**
 * Hợp đồng chung của {@link SessionStore} (TC-46, TC-54, TC-130..132, ADR-0005): cùng một bộ test
 * phải xanh cho cả Redis và in-memory. Thời gian trong test rất ngắn (mili giây) để Redis dùng TTL
 * thật; in-memory dùng đồng hồ giả.
 */
abstract class SessionStoreContract {

    static final Duration TTL = Duration.ofMillis(600);
    static final Duration WINDOW = Duration.ofMillis(600);
    static final Duration LOCK = Duration.ofMillis(600);
    static final Duration AFTER = Duration.ofMillis(800); // lớn hơn mọi TTL ở trên
    static final int MAX = 5;

    abstract SessionStore store();

    /** Cho thời gian trôi: đồng hồ giả (in-memory) hoặc ngủ thật (Redis). */
    abstract void passTime(Duration d);

    /** Mô phỏng khóa đếm mất TTL (PERSIST ở Redis). */
    abstract void loseFailureTtl(String phoneKey);

    private static String id() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    // ---- Phiên / xoay vòng (TC-54, TC-130) ----

    @Test
    void rotateActiveTokenSucceedsAndNewTokenIsUsable() {
        UUID uid = UUID.randomUUID();
        String a = id(), b = id(), c = id();
        store().createSession(a, uid, TTL);

        assertThat(store().rotate(a, b, TTL)).isEqualTo(new RotateResult.Ok(uid));
        assertThat(store().rotate(b, c, TTL)).isEqualTo(new RotateResult.Ok(uid));
    }

    @Test
    void reusingRotatedTokenRevokesEverySessionOfTheUser() {
        UUID uid = UUID.randomUUID();
        String a = id(), b = id(), other = id();
        store().createSession(a, uid, TTL);
        store().createSession(other, uid, TTL); // phiên thứ hai của cùng người dùng
        store().rotate(a, b, TTL);

        assertThat(store().rotate(a, id(), TTL)).isEqualTo(new RotateResult.Reused(uid));
        assertThat(store().rotate(b, id(), TTL)).isEqualTo(new RotateResult.NotFound());
        assertThat(store().rotate(other, id(), TTL)).isEqualTo(new RotateResult.NotFound());
    }

    @Test
    void reuseDoesNotTouchOtherUsers() {
        UUID uid = UUID.randomUUID();
        UUID victim = UUID.randomUUID();
        String a = id(), b = id(), v = id(), v2 = id();
        store().createSession(a, uid, TTL);
        store().createSession(v, victim, TTL);
        store().rotate(a, b, TTL);
        store().rotate(a, id(), TTL); // reuse

        assertThat(store().rotate(v, v2, TTL)).isEqualTo(new RotateResult.Ok(victim));
    }

    @Test
    void unknownTokenIsNotFound() {
        assertThat(store().rotate(id(), id(), TTL)).isEqualTo(new RotateResult.NotFound());
    }

    @Test
    void expiredTokenIsNotFound() {
        String a = id();
        store().createSession(a, UUID.randomUUID(), TTL);
        passTime(AFTER);

        assertThat(store().rotate(a, id(), TTL)).isEqualTo(new RotateResult.NotFound());
    }

    @Test
    void rotatedTokenKeepsItsOriginalExpiry() {
        UUID uid = UUID.randomUUID();
        String a = id(), b = id();
        store().createSession(a, uid, TTL);
        store().rotate(a, b, Duration.ofHours(1));
        passTime(AFTER);

        // Token cũ hết hạn gốc: không còn bị coi là "dùng lại".
        assertThat(store().rotate(a, id(), TTL)).isEqualTo(new RotateResult.NotFound());
    }

    @Test
    void revokeAllRemovesOnlyThatUsersSessions() {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        String a = id(), b = id(), c = id();
        store().createSession(a, u1, TTL);
        store().createSession(b, u1, TTL);
        store().createSession(c, u2, TTL);

        store().revokeAll(u1);

        assertThat(store().rotate(a, id(), TTL)).isEqualTo(new RotateResult.NotFound());
        assertThat(store().rotate(b, id(), TTL)).isEqualTo(new RotateResult.NotFound());
        assertThat(store().rotate(c, id(), TTL)).isEqualTo(new RotateResult.Ok(u2));
    }

    @Test
    void revokeAllOfUnknownUserIsHarmless() {
        store().revokeAll(UUID.randomUUID());
    }

    // ---- revoke (TC-141) ----

    @Test
    void revokeActiveRemovesOnlyThatToken() {
        UUID uid = UUID.randomUUID();
        String a = id(), b = id();
        store().createSession(a, uid, TTL);
        store().createSession(b, uid, TTL);

        assertThat(store().revoke(a)).isEqualTo(new RotateResult.Ok(uid));
        assertThat(store().rotate(a, id(), TTL)).isEqualTo(new RotateResult.NotFound());
        assertThat(store().rotate(b, id(), TTL)).isEqualTo(new RotateResult.Ok(uid));
    }

    @Test
    void revokeTwiceSecondIsNotFound() {
        String a = id();
        store().createSession(a, UUID.randomUUID(), TTL);
        store().revoke(a);

        assertThat(store().revoke(a)).isEqualTo(new RotateResult.NotFound());
    }

    @Test
    void revokeUnknownOrExpiredIsNotFound() {
        String a = id();
        store().createSession(a, UUID.randomUUID(), TTL);
        passTime(AFTER);

        assertThat(store().revoke(id())).isEqualTo(new RotateResult.NotFound());
        assertThat(store().revoke(a)).isEqualTo(new RotateResult.NotFound());
    }

    @Test
    void revokeRotatedTokenRevokesAllSessionsOfItsOwnerOnly() {
        UUID uid = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        String a = id(), b = id(), second = id(), o = id();
        store().createSession(a, uid, TTL);
        store().createSession(second, uid, TTL);
        store().createSession(o, other, TTL);
        store().rotate(a, b, TTL);

        assertThat(store().revoke(a)).isEqualTo(new RotateResult.Reused(uid));
        assertThat(store().rotate(b, id(), TTL)).isEqualTo(new RotateResult.NotFound());
        assertThat(store().rotate(second, id(), TTL)).isEqualTo(new RotateResult.NotFound());
        assertThat(store().rotate(o, id(), TTL)).isEqualTo(new RotateResult.Ok(other));
    }

    // ---- Bộ đếm đăng nhập sai (TC-46, TC-131) ----

    @Test
    void lockAfterMaxAttemptsAndKeepsLocking() {
        String k = id();
        for (int i = 1; i <= MAX; i++) {
            assertThat(store().acquireAttempt(k, MAX, WINDOW, LOCK))
                    .isEqualTo(new AttemptResult.Acquired(i));
        }
        var first = store().acquireAttempt(k, MAX, WINDOW, LOCK);
        assertThat(first).isInstanceOf(AttemptResult.Locked.class);
        Duration r1 = ((AttemptResult.Locked) first).remaining();
        assertThat(r1).isPositive().isLessThanOrEqualTo(LOCK);

        passTime(Duration.ofMillis(100));
        var second = store().acquireAttempt(k, MAX, WINDOW, LOCK);
        // Bị từ chối trong lúc khóa không kéo dài khóa và không tăng bộ đếm.
        assertThat(((AttemptResult.Locked) second).remaining()).isLessThan(r1);
    }

    @Test
    void lockExpiresByItself() {
        String k = id();
        for (int i = 0; i < MAX; i++) {
            store().acquireAttempt(k, MAX, WINDOW, LOCK);
        }
        passTime(AFTER);

        assertThat(store().acquireAttempt(k, MAX, WINDOW, LOCK))
                .isEqualTo(new AttemptResult.Acquired(1));
    }

    @Test
    void windowResetsWhenFailuresAreSpreadOut() {
        String k = id();
        store().acquireAttempt(k, MAX, WINDOW, LOCK);
        store().acquireAttempt(k, MAX, WINDOW, LOCK);
        passTime(AFTER);

        assertThat(store().acquireAttempt(k, MAX, WINDOW, LOCK))
                .isEqualTo(new AttemptResult.Acquired(1));
    }

    @Test
    void clearFailuresResetsCounter() {
        String k = id();
        store().acquireAttempt(k, MAX, WINDOW, LOCK);
        store().acquireAttempt(k, MAX, WINDOW, LOCK);
        store().clearFailures(k);

        assertThat(store().acquireAttempt(k, MAX, WINDOW, LOCK))
                .isEqualTo(new AttemptResult.Acquired(1));
    }

    @Test
    void differentKeysAreIndependent() {
        String k1 = id(), k2 = id();
        for (int i = 0; i < MAX; i++) {
            store().acquireAttempt(k1, MAX, WINDOW, LOCK);
        }

        assertThat(store().acquireAttempt(k1, MAX, WINDOW, LOCK))
                .isInstanceOf(AttemptResult.Locked.class);
        assertThat(store().acquireAttempt(k2, MAX, WINDOW, LOCK))
                .isEqualTo(new AttemptResult.Acquired(1));
    }

    @Test
    void lockedCounterThatLostItsTtlIsStillLockedAndGetsTtlBack() {
        String k = id();
        for (int i = 0; i < MAX; i++) {
            store().acquireAttempt(k, MAX, WINDOW, LOCK);
        }
        loseFailureTtl(k);

        var r = store().acquireAttempt(k, MAX, WINDOW, LOCK);
        assertThat(r).isInstanceOf(AttemptResult.Locked.class);
        assertThat(((AttemptResult.Locked) r).remaining()).isPositive();

        passTime(AFTER); // TTL đã được đặt lại nên khóa tự hết
        assertThat(store().acquireAttempt(k, MAX, WINDOW, LOCK))
                .isEqualTo(new AttemptResult.Acquired(1));
    }

    @Test
    void counterBelowMaxThatLostItsTtlStillExpires() {
        String k = id();
        store().acquireAttempt(k, MAX, WINDOW, LOCK);
        loseFailureTtl(k);
        store().acquireAttempt(k, MAX, WINDOW, LOCK); // lần này phải đặt lại TTL cửa sổ
        passTime(AFTER);

        assertThat(store().acquireAttempt(k, MAX, WINDOW, LOCK))
                .isEqualTo(new AttemptResult.Acquired(1));
    }

    // ---- Đồng thời (TC-132) ----

    @Test
    void parallelAttemptsOnOneKeyNeverExceedMax() throws Exception {
        String k = id();
        List<Object> results = runParallel(50, () -> store().acquireAttempt(k, MAX, WINDOW, LOCK));

        long acquired = results.stream().filter(r -> r instanceof AttemptResult.Acquired).count();
        long locked = results.stream().filter(r -> r instanceof AttemptResult.Locked).count();
        assertThat(acquired).isEqualTo(MAX);
        assertThat(locked).isEqualTo(50 - MAX);
    }

    @Test
    void parallelRotateOfOneTokenHasExactlyOneWinner() throws Exception {
        UUID uid = UUID.randomUUID();
        String a = id();
        store().createSession(a, uid, TTL);

        List<Object> results = runParallel(20, () -> store().rotate(a, id(), TTL));

        long winners = results.stream().filter(r -> r instanceof RotateResult.Ok).count();
        assertThat(winners).isEqualTo(1);
    }

    private static List<Object> runParallel(int n, java.util.concurrent.Callable<Object> task)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch ready = new CountDownLatch(n);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(
                        pool.submit(() -> {
                            ready.countDown();
                            go.await();
                            return task.call();
                        }));
            }
            ready.await();
            go.countDown();
            List<Object> out = new ArrayList<>();
            for (Future<Object> f : futures) {
                out.add(f.get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }
}
