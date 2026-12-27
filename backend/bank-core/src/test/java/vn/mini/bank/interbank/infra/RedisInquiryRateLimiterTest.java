package vn.mini.bank.interbank.infra;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.transfer.PolicyViolationException;

class RedisInquiryRateLimiterTest {

    @Test
    void redisFailureRefusesTheInquiry() {
        var redis =
                mock(
                        StringRedisTemplate.class,
                        call -> {
                            throw new RedisConnectionFailureException("down");
                        });
        var limiter = new RedisInquiryRateLimiter(redis, 10, Clock.systemUTC());

        assertThatThrownBy(() -> limiter.acquire(UUID.randomUUID()))
                .isInstanceOfSatisfying(
                        PolicyViolationException.class,
                        e ->
                                org.assertj.core.api.Assertions.assertThat(e.reason())
                                        .isEqualTo(
                                                PolicyViolationException.Reason
                                                        .SERVICE_UNAVAILABLE));
    }
}
