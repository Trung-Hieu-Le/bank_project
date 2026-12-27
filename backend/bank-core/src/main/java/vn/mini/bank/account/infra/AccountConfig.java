package vn.mini.bank.account.infra;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.account.application.OpenAccountService;
import vn.mini.bank.account.domain.OpenRateLimiter;

@Configuration
@EnableConfigurationProperties(AccountProperties.class)
class AccountConfig {

    @Bean
    OpenAccountService.Settings openAccountSettings(AccountProperties p) {
        return new OpenAccountService.Settings(
                p.maxPerUser(),
                p.numberRetries(),
                Duration.ofHours(p.idempotencyTtlHours()),
                p.lockTimeoutMs());
    }

    @Bean
    OpenRateLimiter openRateLimiter(
            AccountProperties p,
            Environment env,
            ObjectProvider<StringRedisTemplate> redis,
            Clock clock) {
        if ("memory".equals(p.store())) {
            if (!env.acceptsProfiles(Profiles.of("demo", "test"))) {
                throw new IllegalStateException(
                        "ACCOUNT_STORE=memory chỉ được dùng ở profile demo hoặc test");
            }
            return new InMemoryOpenRateLimiter(p.openRateLimitPerHour(), clock);
        }
        return new RedisOpenRateLimiter(redis.getObject(), p.openRateLimitPerHour(), clock);
    }
}
