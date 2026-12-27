package vn.mini.bank.transfer.infra;

import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import vn.mini.bank.transfer.application.OtpService;
import vn.mini.bank.transfer.application.OtpSettings;
import vn.mini.bank.transfer.application.TransferSettings;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransferGuard;
import vn.mini.bank.transfer.domain.TransferLimits;

@Configuration
@EnableConfigurationProperties(TransferProperties.class)
@EnableScheduling
class TransferConfig {

    @Bean
    TransferLimits transferLimits(TransferProperties p) {
        return new TransferLimits(p.maxPerTransfer(), p.maxPerDay(), p.otpThreshold());
    }

    @Bean
    TransferSettings transferSettings(TransferProperties p) {
        return new TransferSettings(
                Duration.ofHours(p.idempotencyTtlHours()),
                Duration.ofSeconds(p.idempotencyStaleSeconds()),
                Duration.ofSeconds(p.txTimeoutSeconds()),
                Duration.ofMillis(p.lockTimeoutMs()),
                TransferSettings.BANK_ZONE);
    }

    @Bean
    OtpSettings otpSettings(TransferProperties p, Environment env) {
        if (p.otpExpose() && !env.acceptsProfiles(Profiles.of("demo", "test"))) {
            throw new IllegalStateException(
                    "TRANSFER_OTP_EXPOSE=true chỉ được dùng ở profile demo hoặc test");
        }
        return new OtpSettings(
                p.otpMaxFails(),
                Duration.ofSeconds(p.lockSeconds()),
                Duration.ofSeconds(p.otpTtlSeconds()),
                p.otpExpose(),
                p.rateLimitPerMinute());
    }

    @Bean
    OtpService otpService(TransferProperties p) {
        String secret = p.otpHmacSecret();
        boolean bad = secret == null || secret.length() < 16 || secret.contains("CHANGE_ME");
        if (bad && "redis".equals(p.store())) {
            throw new IllegalStateException(
                    "OTP_HMAC_SECRET thiếu, ngắn hơn 16 ký tự hoặc còn là CHANGE_ME");
        }
        byte[] key =
                bad
                        ? java.util.UUID.randomUUID().toString().getBytes()
                        : secret.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return new OtpService(key);
    }

    /** {@code memory} chỉ ở profile demo/test (như {@code IAM_SESSION_STORE}). */
    @Bean
    TransferGuard transferGuard(
            TransferProperties p,
            OtpSettings o,
            Environment env,
            ObjectProvider<StringRedisTemplate> redis,
            Clock clock) {
        return switch (storeKind(p, env)) {
            case "redis" -> new RedisTransferGuard(redis.getObject(), o, clock);
            default -> new InMemoryTransferStores.Guard(o, clock);
        };
    }

    @Bean
    OtpStore otpStore(
            TransferProperties p,
            Environment env,
            ObjectProvider<StringRedisTemplate> redis,
            Clock clock) {
        return switch (storeKind(p, env)) {
            case "redis" -> new RedisOtpStore(redis.getObject());
            default -> new InMemoryTransferStores.Otps(clock);
        };
    }

    private static String storeKind(TransferProperties p, Environment env) {
        String kind = p.store();
        if ("memory".equals(kind)) {
            if (!env.acceptsProfiles(Profiles.of("demo", "test"))) {
                throw new IllegalStateException(
                        "TRANSFER_STORE=memory chỉ được dùng ở profile demo hoặc test");
            }
            return kind;
        }
        if (!"redis".equals(kind)) {
            throw new IllegalStateException("TRANSFER_STORE phải là redis hoặc memory");
        }
        return kind;
    }
}
