package vn.mini.bank.account.infra;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.account.domain.OpenRateLimiter;

/** Cửa sổ cố định theo giờ (DD D4). Mọi lỗi Redis → 503 (fail-closed). */
final class RedisOpenRateLimiter implements OpenRateLimiter {

    private static final String KEY = "account:open:rl:";
    private final StringRedisTemplate redis;
    private final int limitPerHour;
    private final Clock clock;
    private final DefaultRedisScript<List> script = new DefaultRedisScript<>();

    RedisOpenRateLimiter(StringRedisTemplate redis, int limitPerHour, Clock clock) {
        this.redis = redis;
        this.limitPerHour = limitPerHour;
        this.clock = clock;
        script.setScriptSource(
                new ResourceScriptSource(
                        new ClassPathResource("redis/account-open-rate-limit.lua")));
        script.setResultType(List.class);
    }

    private static <T> T call(Supplier<T> op) {
        try {
            return op.get();
        } catch (RuntimeException e) {
            throw new AccountException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    @Override
    public void acquire(UUID userId) {
        long window = clock.instant().getEpochSecond() / OpenRateLimiter.WINDOW_SECONDS;
        List<?> r =
                call(() ->
                        redis.execute(
                                script,
                                List.of(KEY + userId + ":" + window),
                                Integer.toString(limitPerHour),
                                Long.toString(OpenRateLimiter.WINDOW_SECONDS * 1000)));
        if (r == null || r.isEmpty()) {
            throw new AccountException(AccountErrorCode.SERVICE_UNAVAILABLE);
        }
        if ("LIMITED".equals(String.valueOf(r.get(0)))) {
            long ms = Long.parseLong(String.valueOf(r.get(1)));
            throw new AccountException(
                    AccountErrorCode.RATE_LIMITED, Math.max(1, (ms + 999) / 1000));
        }
    }
}
