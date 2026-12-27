package vn.mini.bank.iam.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * TC-121: khóa JWT thiếu/ngắn/sai định dạng → không khởi động; khóa không lộ qua lỗi hay toString.
 */
class JwtPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(JwtProperties.class)
    static class Cfg {}

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(Cfg.class);

    private static String key(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    private ApplicationContextRunner with(String signingKey) {
        var r =
                runner.withPropertyValues(
                        "iam.jwt.issuer=i",
                        "iam.jwt.audience=a",
                        "iam.jwt.access-ttl-seconds=900",
                        "iam.jwt.refresh-ttl-seconds=1209600");
        return signingKey == null ? r : r.withPropertyValues("iam.jwt.signing-key=" + signingKey);
    }

    @Test
    void missingKeyPreventsStartup() {
        with(null).run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void blankKeyPreventsStartup() {
        with("   ").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void keyShorterThan32BytesPreventsStartupAndIsNotLeaked() {
        String shortKey = key(31);
        with(shortKey)
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(stack(ctx.getStartupFailure())).doesNotContain(shortKey);
                });
    }

    @Test
    void keyOf32BytesIsAccepted() {
        with(key(32)).run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void invalidBase64PreventsStartupAndIsNotLeaked() {
        String bad = "!!!not-base64!!!" + "x".repeat(40);
        with(bad)
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(stack(ctx.getStartupFailure())).doesNotContain(bad);
                });
    }

    @Test
    void toStringDoesNotContainTheKey() {
        String k = key(48);
        with(k).run(ctx ->
                assertThat(ctx.getBean(JwtProperties.class).toString()).doesNotContain(k));
    }

    @Test
    void missingIssuerOrAudiencePreventsStartup() {
        runner.withPropertyValues(
                        "iam.jwt.signing-key=" + key(48),
                        "iam.jwt.access-ttl-seconds=900",
                        "iam.jwt.refresh-ttl-seconds=1209600")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    private static String stack(Throwable t) {
        var sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            sb.append(c).append('\n');
        }
        return sb.toString();
    }
}
