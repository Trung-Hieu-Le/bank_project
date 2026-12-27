package vn.mini.bank.transfer.infra;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;

/** HMAC của OTP ở Redis ({@code transfer:otp:{ref}}) kèm TTL; lỗi Redis → 503. */
final class RedisOtpStore implements OtpStore {

    private static final String KEY = "transfer:otp:";

    private final StringRedisTemplate redis;

    RedisOtpStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    private static <T> T call(Supplier<T> op) {
        try {
            return op.get();
        } catch (RuntimeException e) {
            throw new TransferException(TransferErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    @Override
    public void put(UUID ref, String hmac, Duration ttl) {
        call(() -> {
            redis.opsForValue().set(KEY + ref, hmac, ttl);
            return null;
        });
    }

    @Override
    public Optional<String> get(UUID ref) {
        return Optional.ofNullable(call(() -> redis.opsForValue().get(KEY + ref)));
    }

    @Override
    public void delete(UUID ref) {
        call(() -> redis.delete(KEY + ref));
    }
}
