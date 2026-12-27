package vn.mini.bank.interbank.infra;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import vn.mini.bank.interbank.domain.InquiryRateLimiter;
import vn.mini.bank.transfer.PolicyViolationException;
import vn.mini.bank.transfer.PolicyViolationException.Reason;

/** Cửa sổ cố định theo phút, đếm bằng Lua nguyên tử. Mọi lỗi Redis → 503 (fail-closed). */
final class RedisInquiryRateLimiter implements InquiryRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisInquiryRateLimiter.class);
    private static final String KEY = "interbank:inquiry:rl:";

    private final StringRedisTemplate redis;
    private final int limitPerMinute;
    private final Clock clock;
    private final DefaultRedisScript<List> script = new DefaultRedisScript<>();

    RedisInquiryRateLimiter(StringRedisTemplate redis, int limitPerMinute, Clock clock) {
        this.redis = redis;
        this.limitPerMinute = limitPerMinute;
        this.clock = clock;
        script.setScriptSource(
                new ResourceScriptSource(
                        new ClassPathResource("redis/interbank-inquiry-rate-limit.lua")));
        script.setResultType(List.class);
    }

    @Override
    public void acquire(UUID userId) {
        long minute = clock.instant().getEpochSecond() / 60;
        List<?> r;
        try {
            r =
                    redis.execute(
                            script,
                            List.of(KEY + userId + ":" + minute),
                            Integer.toString(limitPerMinute),
                            "60000");
        } catch (RuntimeException e) {
            log.warn("inquiry rate limit unavailable: {}", e.getClass().getSimpleName());
            throw new PolicyViolationException(Reason.SERVICE_UNAVAILABLE, 0);
        }
        if (r == null || r.size() < 2) {
            throw new PolicyViolationException(Reason.SERVICE_UNAVAILABLE, 0);
        }
        if ("LIMITED".equals(String.valueOf(r.get(0)))) {
            long ms = Long.parseLong(String.valueOf(r.get(1)));
            throw new PolicyViolationException(Reason.RATE_LIMITED, Math.max(1, (ms + 999) / 1000));
        }
    }
}
