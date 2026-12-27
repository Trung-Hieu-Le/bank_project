package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.iam.domain.SessionStore;
import vn.mini.bank.support.AbstractContainerTest;

/** Chạy hợp đồng chung trên Redis thật (Testcontainers). Cần {@code MVN_DOCKER_SOCKET=1}. */
class RedisSessionStoreTest extends SessionStoreContract {

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate template;
    private static RedisSessionStore store;

    @BeforeAll
    static void connect() {
        factory =
                new LettuceConnectionFactory(
                        new RedisStandaloneConfiguration(
                                AbstractContainerTest.redisHost(),
                                AbstractContainerTest.redisPort()));
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        store = new RedisSessionStore(template);
    }

    @AfterAll
    static void close() {
        factory.destroy();
    }

    @Override
    SessionStore store() {
        return store;
    }

    @Override
    void passTime(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    void loseFailureTtl(String phoneKey) {
        template.persist(RedisSessionStore.FAIL + phoneKey);
    }

    @Test
    void keysContainOnlyHashesAndEveryKeyHasATtl() {
        UUID uid = UUID.randomUUID();
        String hash = "ab".repeat(32);
        store.createSession(hash, uid, Duration.ofMinutes(5));
        store.acquireAttempt("cd".repeat(32), 5, Duration.ofMinutes(5), Duration.ofMinutes(5));

        Set<String> keys = template.keys("iam:*");
        assertThat(keys).contains(RedisSessionStore.RT + hash, RedisSessionStore.RTU + uid);
        for (String key : keys) {
            // -1 = khóa không có TTL (phiên/khóa vĩnh viễn); -2 = vừa hết hạn trong lúc quét.
            // Dùng mili giây vì TTL tính giây làm tròn về 0 với khóa sống dưới 1 giây (của các
            // test khác dùng chung Redis).
            assertThat(template.getExpire(key, TimeUnit.MILLISECONDS))
                    .as("TTL của %s", key)
                    .isNotEqualTo(-1L);
        }
        assertThat(template.getExpire(RedisSessionStore.RT + hash, TimeUnit.MILLISECONDS))
                .isPositive();
        assertThat(template.getExpire(RedisSessionStore.RTU + uid, TimeUnit.MILLISECONDS))
                .isPositive();
    }
}
