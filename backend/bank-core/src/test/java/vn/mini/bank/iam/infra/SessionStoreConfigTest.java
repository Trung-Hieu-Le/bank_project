package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.iam.domain.SessionStore;

/** TC-122: chọn cài đặt kho phiên; `memory` chỉ ở profile demo/test, ngoài đó dừng khởi động. */
class SessionStoreConfigTest {

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner()
                    .withUserConfiguration(SessionStoreConfig.class)
                    .withBean(Clock.class, Clock::systemUTC)
                    .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class));

    @Test
    void defaultIsRedis() {
        runner.run(ctx ->
                assertThat(ctx.getBean(SessionStore.class)).isInstanceOf(RedisSessionStore.class));
    }

    @Test
    void memoryWithoutDemoOrTestProfileRefusesToStart() {
        runner.withPropertyValues("iam.session-store=memory")
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(ctx.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalStateException.class);
                });
    }

    @Test
    void memoryWithProdLikeProfileRefusesToStart() {
        runner.withPropertyValues("iam.session-store=memory", "spring.profiles.active=prod")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void memoryIsAllowedInDemoAndTestProfiles() {
        for (String profile : new String[] {"demo", "test"}) {
            runner.withPropertyValues(
                            "iam.session-store=memory", "spring.profiles.active=" + profile)
                    .run(ctx ->
                            assertThat(ctx.getBean(SessionStore.class))
                                    .isInstanceOf(InMemorySessionStore.class));
        }
    }

    @Test
    void unknownKindRefusesToStart() {
        runner.withPropertyValues("iam.session-store=mongo")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
