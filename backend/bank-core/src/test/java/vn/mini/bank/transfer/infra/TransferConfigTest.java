package vn.mini.bank.transfer.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Review m3: {@code TRANSFER_OTP_EXPOSE=true} chỉ được bật ở profile demo/test. */
class TransferConfigTest {

    private static TransferProperties props(boolean expose) {
        return new TransferProperties(
                500_000_000L,
                1_000_000_000L,
                10_000_000L,
                24,
                120,
                30,
                3000,
                10,
                5,
                900,
                300,
                expose,
                "x".repeat(32),
                "redis",
                60);
    }

    @Test
    void exposeIsRefusedOutsideDemoAndTest() {
        assertThatThrownBy(
                        () -> new TransferConfig().otpSettings(props(true), new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() ->
                        new TransferConfig()
                                .otpSettings(
                                        props(true),
                                        new MockEnvironment()
                                                .withProperty("spring.profiles.active", "prod")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void exposeIsAllowedInTestProfileAndOffByDefault() {
        var test = new MockEnvironment();
        test.setActiveProfiles("test");
        assertThat(new TransferConfig().otpSettings(props(true), test).expose()).isTrue();
        assertThat(new TransferConfig().otpSettings(props(false), new MockEnvironment()).expose())
                .isFalse();
    }
}
