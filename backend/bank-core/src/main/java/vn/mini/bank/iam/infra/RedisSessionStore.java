package vn.mini.bank.iam.infra;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import vn.mini.bank.iam.domain.AttemptResult;
import vn.mini.bank.iam.domain.RotateResult;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.iam.domain.SessionStoreUnavailableException;

/**
 * Cài đặt Redis (DD §5.4, §6.2). Mọi thao tác nhiều bước chạy trong một script Lua nên nguyên tử.
 * Timeout lệnh do cấu hình client ({@code spring.data.redis.timeout}); mọi lỗi/timeout/ngắt kết nối
 * đều thành {@link SessionStoreUnavailableException} (fail-closed). Không retry ngầm.
 *
 * <p>Script đụng khóa động ({@code rtu}) nên chỉ chạy trên Redis đơn lẻ, chưa hỗ trợ Cluster.
 */
public final class RedisSessionStore implements SessionStore {

    static final String RT = "iam:rt:";
    static final String RTU = "iam:rtu:";
    static final String FAIL = "iam:fail:";

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<List> rotateScript = script("redis/rotate.lua");
    private final DefaultRedisScript<List> acquireScript = script("redis/acquire_attempt.lua");
    private final DefaultRedisScript<List> revokeOneScript = script("redis/revoke.lua");
    private final DefaultRedisScript<Long> createScript = longScript("redis/create_session.lua");
    private final DefaultRedisScript<Long> revokeScript = longScript("redis/revoke_all.lua");

    public RedisSessionStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void createSession(String tokenHash, UUID userId, Duration ttl) {
        call(() ->
                redis.execute(
                        createScript,
                        List.of(RT + tokenHash, RTU + userId),
                        userId.toString(),
                        Long.toString(ttl.toMillis()),
                        tokenHash));
    }

    @Override
    public RotateResult rotate(String oldHash, String newHash, Duration ttl) {
        List<?> r =
                call(() ->
                        redis.execute(
                                rotateScript,
                                List.of(RT + oldHash, RT + newHash),
                                RT,
                                RTU,
                                Long.toString(ttl.toMillis()),
                                newHash));
        return toRotateResult("rotate", r);
    }

    @Override
    public RotateResult revoke(String tokenHash) {
        List<?> r =
                call(() ->
                        redis.execute(
                                revokeOneScript, List.of(RT + tokenHash), RT, RTU, tokenHash));
        return toRotateResult("revoke", r);
    }

    private static RotateResult toRotateResult(String op, List<?> r) {
        if (r == null || r.isEmpty()) {
            throw new SessionStoreUnavailableException(op + ": empty reply", null);
        }
        return switch (String.valueOf(r.get(0))) {
            case "OK" -> new RotateResult.Ok(UUID.fromString(String.valueOf(r.get(1))));
            case "REUSED" -> new RotateResult.Reused(UUID.fromString(String.valueOf(r.get(1))));
            case "NOT_FOUND" -> new RotateResult.NotFound();
            default -> throw new SessionStoreUnavailableException(op + ": bad reply " + r, null);
        };
    }

    @Override
    public void revokeAll(UUID userId) {
        call(() -> redis.execute(revokeScript, List.of(RTU + userId), RT));
    }

    @Override
    public AttemptResult acquireAttempt(String phoneKey, int max, Duration window, Duration lock) {
        List<?> r =
                call(() ->
                        redis.execute(
                                acquireScript,
                                List.of(FAIL + phoneKey),
                                Integer.toString(max),
                                Long.toString(window.toMillis()),
                                Long.toString(lock.toMillis())));
        if (r == null || r.size() < 2) {
            throw new SessionStoreUnavailableException("acquire: bad reply", null);
        }
        long n = ((Number) r.get(1)).longValue();
        return switch (String.valueOf(r.get(0))) {
            case "ACQUIRED" -> new AttemptResult.Acquired((int) n);
            case "LOCKED" -> new AttemptResult.Locked(Duration.ofMillis(n));
            default -> throw new SessionStoreUnavailableException("acquire: bad reply " + r, null);
        };
    }

    @Override
    public void clearFailures(String phoneKey) {
        call(() -> redis.delete(FAIL + phoneKey));
    }

    private static <T> T call(java.util.function.Supplier<T> op) {
        try {
            return op.get();
        } catch (DataAccessException e) {
            throw new SessionStoreUnavailableException("session store unavailable", e);
        }
    }

    private static DefaultRedisScript<List> script(String path) {
        DefaultRedisScript<List> s = new DefaultRedisScript<>();
        s.setLocation(new ClassPathResource(path));
        s.setResultType(List.class);
        return s;
    }

    private static DefaultRedisScript<Long> longScript(String path) {
        DefaultRedisScript<Long> s = new DefaultRedisScript<>();
        s.setLocation(new ClassPathResource(path));
        s.setResultType(Long.class);
        return s;
    }
}
