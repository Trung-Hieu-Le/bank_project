package vn.mini.bank.transfer.domain;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** Lưu HMAC của OTP theo mã lệnh, có TTL. Không bao giờ lưu OTP rõ. */
public interface OtpStore {

    void put(UUID transferRef, String hmac, Duration ttl);

    Optional<String> get(UUID transferRef);

    void delete(UUID transferRef);
}
