package vn.mini.bank.transfer.infra;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import vn.mini.bank.transfer.application.OtpSettings;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;

/**
 * Cài đặt Redis (DD §5.3): đếm/khóa là Lua nguyên tử; lỗi/timeout → 503 (fail-closed). Khóa động
 * trong script nên chỉ chạy trên Redis đơn lẻ.
 */
final class RedisTransferGuard implements TransferGuard {

    static final String RL = "transfer:rl:";
    static final String FAIL = "transfer:otpfail:";

    private final StringRedisTemplate redis;
    private final OtpSettings settings;
    private final Clock clock;
    private final DefaultRedisScript<List> rateScript = script("redis/transfer-rate-limit.lua");
    private final DefaultRedisScript<List> attemptScript = script("redis/transfer-otp-attempt.lua");

    RedisTransferGuard(StringRedisTemplate redis, OtpSettings settings, Clock clock) {
        this.redis = redis;
        this.settings = settings;
        this.clock = clock;
    }

    private static DefaultRedisScript<List> script(String path) {
        var s = new DefaultRedisScript<List>();
        s.setScriptSource(new ResourceScriptSource(new ClassPathResource(path)));
        s.setResultType(List.class);
        return s;
    }

    private static <T> T call(Supplier<T> op) {
        try {
            return op.get();
        } catch (RuntimeException e) {
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    @Override
    public void checkNotLocked(UUID userId) {
        String key = FAIL + userId;
        String v = call(() -> redis.opsForValue().get(key));
        if (v != null && Integer.parseInt(v) >= settings.maxFails()) {
            Long ttl = call(() -> redis.getExpire(key, java.util.concurrent.TimeUnit.SECONDS));
            throw new TransferException(
                    TransferErrorCode.TRANSFER_LOCKED,
                    Math.max(1, ttl == null ? settings.lock().toSeconds() : ttl));
        }
    }

    @Override
    public void acquireRateSlot(UUID userId) {
        long minute = clock.instant().getEpochSecond() / 60;
        List<?> r =
                call(() ->
                        redis.execute(
                                rateScript,
                                List.of(RL + userId + ":" + minute),
                                Integer.toString(settings.rateLimitPerMinute()),
                                "60000"));
        if (r == null || r.isEmpty()) {
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
        if ("LIMITED".equals(String.valueOf(r.get(0)))) {
            long ms = Long.parseLong(String.valueOf(r.get(1)));
            throw new TransferException(
                    TransferErrorCode.RATE_LIMITED, Math.max(1, (ms + 999) / 1000));
        }
    }

    @Override
    public int acquireOtpAttempt(UUID userId) {
        long lockMs = settings.lock().toMillis();
        List<?> r =
                call(() ->
                        redis.execute(
                                attemptScript,
                                List.of(FAIL + userId),
                                Integer.toString(settings.maxFails()),
                                Long.toString(lockMs),
                                Long.toString(lockMs)));
        if (r == null || r.size() < 2) {
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
        long n = Long.parseLong(String.valueOf(r.get(1)));
        if ("LOCKED".equals(String.valueOf(r.get(0)))) {
            throw new TransferException(
                    TransferErrorCode.TRANSFER_LOCKED, Math.max(1, (n + 999) / 1000));
        }
        return (int) n;
    }

    @Override
    public void clearOtpFailures(UUID userId) {
        call(() -> redis.delete(FAIL + userId));
    }
}
