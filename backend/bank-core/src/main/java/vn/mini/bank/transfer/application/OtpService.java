package vn.mini.bank.transfer.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sinh OTP 6 chữ số và băm HMAC-SHA256 (khóa {@code OTP_HMAC_SECRET}, thông điệp {@code ref:otp}).
 * So sánh hằng thời gian. Không log OTP.
 */
public final class OtpService {

    private final SecureRandom random = new SecureRandom();
    private final byte[] key;

    public OtpService(byte[] key) {
        this.key = key.clone();
    }

    public String generate() {
        return String.format("%06d", random.nextInt(1_000_000));
    }

    public String hmac(UUID ref, String otp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of()
                    .formatHex(mac.doFinal((ref + ":" + otp).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    public boolean matches(UUID ref, String otp, String storedHmac) {
        return MessageDigest.isEqual(
                hmac(ref, otp).getBytes(StandardCharsets.UTF_8),
                storedHmac.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
        return "OtpService[redacted]";
    }
}
