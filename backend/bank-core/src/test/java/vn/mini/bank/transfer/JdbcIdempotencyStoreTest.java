package vn.mini.bank.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.common.idempotency.IdempotencyStore;
import vn.mini.bank.common.idempotency.IdempotencyStore.State;
import vn.mini.bank.support.AbstractContainerTest;

/** T7: vòng đời idempotency, fence D9, dọn treo. Dữ liệu giả. */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class JdbcIdempotencyStoreTest extends AbstractContainerTest {

    @Autowired IdempotencyStore store;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;

    private UUID user;
    private static final String HASH = "a".repeat(64);

    @BeforeEach
    void newUser() {
        user = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO app_user (id, phone, password_hash, role)"
                                + " VALUES (:id, :phone, :h, 'CUSTOMER')")
                .param("id", user)
                .param(
                        "phone",
                        "+849"
                                + String.format(
                                        "%08d",
                                        Math.abs(user.getLeastSignificantBits() % 100_000_000L)))
                .param("h", "x".repeat(60))
                .update();
    }

    private boolean inTx(java.util.function.BooleanSupplier body) {
        return Boolean.TRUE.equals(tx.execute(s -> body.getAsBoolean()));
    }

    private String key() {
        return "key-" + UUID.randomUUID();
    }

    /** Lệnh tối thiểu giữa hai tài khoản hệ thống để thỏa FK transfer_ref. */
    private UUID transfer() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID t = UUID.randomUUID();
        for (UUID acc : new UUID[] {a, b}) {
            jdbc.sql(
                            "INSERT INTO account (id, is_system, account_number)"
                                    + " VALUES (:id, true, :n)")
                    .param("id", acc)
                    .param(
                            "n",
                            String.format(
                                    "6%011d",
                                    Math.abs(acc.getLeastSignificantBits() % 100_000_000_000L)))
                    .update();
        }
        jdbc.sql(
                        "INSERT INTO transfer (id, source_account_id, destination_account_id,"
                                + " destination_number, amount, status, error_code)"
                                + " VALUES (:id, :a, :b, '000000000000', 1, 'FAILED', 'X')")
                .param("id", t)
                .param("a", a)
                .param("b", b)
                .update();
        return t;
    }

    @Test
    void reserveThenFindThenDuplicateReserveFails() {
        String k = key();
        UUID attempt = UUID.randomUUID();
        assertThat(store.reserve(user, k, HASH, attempt, Duration.ofHours(24))).isTrue();
        var r = store.find(user, k).orElseThrow();
        assertThat(r.state()).isEqualTo(State.IN_PROGRESS);
        assertThat(r.attemptId()).isEqualTo(attempt);
        assertThat(r.transferRef()).isNull();
        assertThat(store.reserve(user, k, HASH, UUID.randomUUID(), Duration.ofHours(24))).isFalse();
        assertThat(store.find(user, k).orElseThrow().attemptId()).isEqualTo(attempt);
    }

    @Test
    void sameKeyDifferentPrincipalsAreIndependent() {
        String k = key();
        UUID other = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO app_user (id, phone, password_hash, role)"
                                + " VALUES (:id, '+84900000001', :h, 'CUSTOMER')"
                                + " ON CONFLICT DO NOTHING")
                .param("id", other)
                .param("h", "x".repeat(60))
                .update();
        UUID second =
                jdbc.sql("SELECT id FROM app_user WHERE phone = '+84900000001'")
                        .query(UUID.class)
                        .single();
        assertThat(store.reserve(user, k, HASH, UUID.randomUUID(), Duration.ofHours(1))).isTrue();
        assertThat(store.reserve(second, k, HASH, UUID.randomUUID(), Duration.ofHours(1))).isTrue();
    }

    @Test
    void fenceAttachesOnceAndOnlyForOwnAttempt() {
        String k = key();
        UUID attempt = UUID.randomUUID();
        store.reserve(user, k, HASH, attempt, Duration.ofHours(1));
        UUID t = transfer();
        boolean wrong = tx.execute(s -> store.attachTransfer(user, k, UUID.randomUUID(), t));
        assertThat(wrong).isFalse();
        boolean ok = tx.execute(s -> store.attachTransfer(user, k, attempt, t));
        assertThat(ok).isTrue();
        boolean again = tx.execute(s -> store.attachTransfer(user, k, attempt, t));
        assertThat(again).isFalse();
        assertThat(store.find(user, k).orElseThrow().transferRef()).isEqualTo(t);
    }

    @Test
    void fenceNeedsCallerTransaction() {
        String k = key();
        UUID attempt = UUID.randomUUID();
        store.reserve(user, k, HASH, attempt, Duration.ofHours(1));
        assertThatThrownBy(() -> store.attachTransfer(user, k, attempt, UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void fenceRollsBackWithCallerTransaction() {
        String k = key();
        UUID attempt = UUID.randomUUID();
        store.reserve(user, k, HASH, attempt, Duration.ofHours(1));
        UUID t = transfer();
        tx.executeWithoutResult(s -> {
            assertThat(store.attachTransfer(user, k, attempt, t)).isTrue();
            s.setRollbackOnly();
        });
        assertThat(store.find(user, k).orElseThrow().transferRef()).isNull();
    }

    @Test
    void deferredFkRejectsRefToMissingTransferAtCommit() {
        String k = key();
        UUID attempt = UUID.randomUUID();
        store.reserve(user, k, HASH, attempt, Duration.ofHours(1));
        assertThatThrownBy(() ->
                        tx.executeWithoutResult(
                                s -> store.attachTransfer(user, k, attempt, UUID.randomUUID())))
                .isInstanceOf(Exception.class);
        assertThat(store.find(user, k).orElseThrow().transferRef()).isNull();
    }

    @Test
    void completeStoresSnapshotOnlyForOwnAttempt() {
        String k = key();
        UUID attempt = UUID.randomUUID();
        store.reserve(user, k, HASH, attempt, Duration.ofHours(1));
        assertThat(store.complete(user, k, UUID.randomUUID(), 200, "{}")).isFalse();
        assertThat(store.complete(user, k, attempt, 422, "{\"a\":1}")).isTrue();
        var r = store.find(user, k).orElseThrow();
        assertThat(r.state()).isEqualTo(State.DONE);
        assertThat(r.httpStatus()).isEqualTo(422);
        assertThat(r.responseBody()).isEqualTo("{\"a\":1}");
        assertThat(store.complete(user, k, attempt, 200, "{}")).isFalse();
    }

    @Test
    void releaseDeletesOnlyUnattachedOwnReservation() {
        String k = key();
        UUID attempt = UUID.randomUUID();
        store.reserve(user, k, HASH, attempt, Duration.ofHours(1));
        assertThat(store.releaseIfUnattached(user, k, UUID.randomUUID())).isFalse();
        UUID t = transfer();
        tx.executeWithoutResult(s -> store.attachTransfer(user, k, attempt, t));
        assertThat(store.releaseIfUnattached(user, k, attempt)).isFalse();
        assertThat(store.find(user, k)).isPresent();

        String k2 = key();
        UUID a2 = UUID.randomUUID();
        store.reserve(user, k2, HASH, a2, Duration.ofHours(1));
        assertThat(store.releaseIfUnattached(user, k2, a2)).isTrue();
        assertThat(store.find(user, k2)).isEmpty();
    }

    @Test
    void expiredDoneIsOverwrittenButExpiredInProgressAndLiveDoneAreNot() {
        String k = key();
        UUID a1 = UUID.randomUUID();
        store.reserve(user, k, HASH, a1, Duration.ofHours(1));
        store.complete(user, k, a1, 200, "{}");
        // còn hiệu lực: không ghi đè
        assertThat(store.reserve(user, k, HASH, UUID.randomUUID(), Duration.ofHours(1))).isFalse();
        // hết hạn: ghi đè, trạng thái về IN_PROGRESS, bỏ ref/snapshot cũ
        jdbc.sql(
                        "UPDATE idempotency_record SET expires_at = now() - interval '1 minute'"
                                + " WHERE principal_id = :p AND idempotency_key = :k")
                .param("p", user)
                .param("k", k)
                .update();
        UUID a2 = UUID.randomUUID();
        assertThat(store.reserve(user, k, "b".repeat(64), a2, Duration.ofHours(1))).isTrue();
        var r = store.find(user, k).orElseThrow();
        assertThat(r.state()).isEqualTo(State.IN_PROGRESS);
        assertThat(r.attemptId()).isEqualTo(a2);
        assertThat(r.requestHash()).isEqualTo("b".repeat(64));
        assertThat(r.responseBody()).isNull();

        // IN_PROGRESS quá hạn không bị ghi đè (chỉ reaper quyết)
        jdbc.sql(
                        "UPDATE idempotency_record SET expires_at = now() - interval '1 minute'"
                                + " WHERE principal_id = :p AND idempotency_key = :k")
                .param("p", user)
                .param("k", k)
                .update();
        assertThat(store.reserve(user, k, HASH, UUID.randomUUID(), Duration.ofHours(1))).isFalse();
    }

    @Test
    void reaperSeesStaleOnlyAndSkipsLockedRows() throws Exception {
        String stale = key();
        String fresh = key();
        UUID aStale = UUID.randomUUID();
        store.reserve(user, stale, HASH, aStale, Duration.ofHours(1));
        store.reserve(user, fresh, HASH, UUID.randomUUID(), Duration.ofHours(1));
        jdbc.sql(
                        "UPDATE idempotency_record SET created_at = now() - interval '10 minutes'"
                                + " WHERE principal_id = :p AND idempotency_key = :k")
                .param("p", user)
                .param("k", stale)
                .update();

        // một transaction giữ khóa dòng treo (như T-Money đang chạy): reaper phải bỏ qua
        var holder = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        var done =
                pool.submit(() ->
                        tx.executeWithoutResult(s -> {
                            store.attachTransfer(user, stale, aStale, UUID.randomUUID());
                            holder.countDown();
                            try {
                                release.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            s.setRollbackOnly();
                        }));
        holder.await();
        int seenWhileLocked =
                tx.execute(s ->
                        (int)
                                store.lockStale(Duration.ofMinutes(2), 10).stream()
                                        .filter(r -> r.principalId().equals(user))
                                        .count());
        assertThat(seenWhileLocked).isZero();
        release.countDown();
        done.get();
        pool.shutdown();

        var seen =
                tx.execute(s ->
                        store.lockStale(Duration.ofMinutes(2), 10).stream()
                                .filter(r -> r.principalId().equals(user))
                                .toList());
        assertThat(seen).extracting(r -> r.key()).containsExactly(stale);
    }

    @Test
    void reaperCompletesAttachedAndDeletesUnattached() {
        String withRef = key();
        String noRef = key();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        store.reserve(user, withRef, HASH, a1, Duration.ofHours(1));
        store.reserve(user, noRef, HASH, a2, Duration.ofHours(1));
        UUID t = transfer();
        tx.executeWithoutResult(s -> store.attachTransfer(user, withRef, a1, t));

        assertThat(inTx(() -> store.deleteStaleUnattached(user, withRef))).isFalse();
        assertThat(inTx(() -> store.completeStale(user, noRef, 200, "{}"))).isFalse();
        assertThat(inTx(() -> store.completeStale(user, withRef, 200, "{}"))).isTrue();
        assertThat(inTx(() -> store.deleteStaleUnattached(user, noRef))).isTrue();
        assertThat(store.find(user, withRef).orElseThrow().state()).isEqualTo(State.DONE);
        assertThat(store.find(user, noRef)).isEmpty();
    }

    @Test
    void deleteExpiredDoneRemovesOnlyExpiredDone() {
        String expired = key();
        String live = key();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        store.reserve(user, expired, HASH, a1, Duration.ofHours(1));
        store.reserve(user, live, HASH, a2, Duration.ofHours(1));
        store.complete(user, expired, a1, 200, "{}");
        store.complete(user, live, a2, 200, "{}");
        jdbc.sql(
                        "UPDATE idempotency_record SET expires_at = now() - interval '1 minute'"
                                + " WHERE principal_id = :p AND idempotency_key = :k")
                .param("p", user)
                .param("k", expired)
                .update();
        assertThat(store.deleteExpiredDone(1000)).isGreaterThanOrEqualTo(1);
        assertThat(store.find(user, expired)).isEmpty();
        assertThat(store.find(user, live)).isPresent();
    }
}
