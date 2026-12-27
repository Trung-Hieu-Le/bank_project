package vn.mini.bank.iam.infra;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.iam.domain.SessionStore;

/**
 * Chọn cài đặt {@link SessionStore} theo {@code IAM_SESSION_STORE} (DD §8). {@code memory} chỉ được
 * dùng ở profile {@code demo} hoặc {@code test}: ngoài đó dừng khởi động để không vô tình chạy
 * production mà mất phiên khi khởi động lại và không chia sẻ giữa các instance.
 */
@Configuration
class SessionStoreConfig {

    @Bean
    SessionStore sessionStore(
            @Value("${iam.session-store:redis}") String kind,
            Environment env,
            org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> redis,
            Clock clock) {
        return switch (kind) {
            case "redis" -> new RedisSessionStore(redis.getObject());
            case "memory" -> {
                if (!env.acceptsProfiles(Profiles.of("demo", "test"))) {
                    throw new IllegalStateException(
                            "IAM_SESSION_STORE=memory chỉ được dùng ở profile demo hoặc test");
                }
                yield new InMemorySessionStore(clock);
            }
            default ->
                    throw new IllegalStateException(
                            "IAM_SESSION_STORE phải là redis hoặc memory, nhận: " + kind);
        };
    }
}
