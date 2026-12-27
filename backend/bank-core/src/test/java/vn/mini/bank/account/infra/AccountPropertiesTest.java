package vn.mini.bank.account.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class AccountPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(AccountProperties.class)
    static class Cfg {}

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(Cfg.class);

    @Test
    void bindsAllValues() {
        runner.withPropertyValues(
                        "account.max-per-user=10",
                        "account.open-rate-limit-per-hour=5",
                        "account.number-retries=5",
                        "account.idempotency-ttl-hours=24",
                        "account.lock-timeout-ms=3000",
                        "account.store=memory")
                .run(ctx -> {
                    var p = ctx.getBean(AccountProperties.class);
                    assertThat(p.maxPerUser()).isEqualTo(10);
                    assertThat(p.openRateLimitPerHour()).isEqualTo(5);
                    assertThat(p.store()).isEqualTo("memory");
                });
    }

    @Test
    void rejectsNonPositiveValues() {
        assertThatThrownBy(() -> new AccountProperties(0, 5, 5, 24, 3000, "redis"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountProperties(10, 5, 5, 24, 0, "redis"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownStore() {
        assertThatThrownBy(() -> new AccountProperties(10, 5, 5, 24, 3000, "disk"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
