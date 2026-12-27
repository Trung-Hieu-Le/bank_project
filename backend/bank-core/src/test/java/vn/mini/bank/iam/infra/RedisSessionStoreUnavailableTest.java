package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.iam.domain.SessionStoreUnavailableException;

/** TC-133: Redis không kết nối được → mọi thao tác ném lỗi (fail-closed), không trả "cho qua". */
class RedisSessionStoreUnavailableTest {

    private static LettuceConnectionFactory factory;
    private static RedisSessionStore store;

    @BeforeAll
    static void connectToNowhere() {
        // Cổng 1 không có dịch vụ nào lắng nghe.
        factory =
                new LettuceConnectionFactory(
                        new RedisStandaloneConfiguration("127.0.0.1", 1),
                        LettuceClientConfiguration.builder()
                                .commandTimeout(Duration.ofMillis(300))
                                .build());
        factory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        store = new RedisSessionStore(template);
    }

    @AfterAll
    static void close() {
        factory.destroy();
    }

    @Test
    void everyOperationFailsClosed() {
        UUID uid = UUID.randomUUID();
        Duration d = Duration.ofMinutes(1);
        assertThatThrownBy(() -> store.createSession("h", uid, d))
                .isInstanceOf(SessionStoreUnavailableException.class);
        assertThatThrownBy(() -> store.rotate("a", "b", d))
                .isInstanceOf(SessionStoreUnavailableException.class);
        assertThatThrownBy(() -> store.revokeAll(uid))
                .isInstanceOf(SessionStoreUnavailableException.class);
        assertThatThrownBy(() -> store.acquireAttempt("k", 5, d, d))
                .isInstanceOf(SessionStoreUnavailableException.class);
        assertThatThrownBy(() -> store.clearFailures("k"))
                .isInstanceOf(SessionStoreUnavailableException.class);
    }
}
