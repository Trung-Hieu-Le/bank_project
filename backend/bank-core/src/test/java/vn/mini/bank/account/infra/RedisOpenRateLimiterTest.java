package vn.mini.bank.account.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;

/** Review M2: Redis lỗi hoặc trả rỗng → 503 (fail-closed). */
class RedisOpenRateLimiterTest {

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void expectUnavailable(StringRedisTemplate redis) {
        var limiter = new RedisOpenRateLimiter(redis, 5, Clock.systemUTC());
        assertThatThrownBy(() -> limiter.acquire(UUID.randomUUID()))
                .isInstanceOfSatisfying(
                        AccountException.class,
                        e -> assertThat(e.code()).isEqualTo(AccountErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void redisFailureIsServiceUnavailable() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("down"));
        expectUnavailable(redis);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void nullResultIsServiceUnavailable() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(null);
        expectUnavailable(redis);
    }
}
