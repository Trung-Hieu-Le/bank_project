package vn.mini.bank.common.signature;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;

/**
 * Kiểm chữ ký của {@link HmacSigner}. Thiếu header, sai định dạng, lệch giờ quá mức hay sai chữ ký
 * đều trả {@code false} (fail-closed). Phát lại trong cửa sổ thời gian <b>không</b> bị chặn ở đây:
 * nơi nhận phải khử trùng theo mã giao dịch.
 */
public final class HmacVerifier {

    public static final Duration MAX_SKEW = Duration.ofSeconds(300);

    private final HmacSigner signer;
    private final Clock clock;

    public HmacVerifier(HmacSigner signer, Clock clock) {
        this.signer = signer;
        this.clock = clock;
    }

    public boolean verifyRequest(
            String method, String pathAndQuery, String timestamp, String signature, byte[] body) {
        Long epochSecond = fresh(timestamp);
        return epochSecond != null
                && matches(signer.signRequest(method, pathAndQuery, epochSecond, body), signature);
    }

    public boolean verifyResponse(
            int status, String pathAndQuery, String timestamp, String signature, byte[] body) {
        Long epochSecond = fresh(timestamp);
        return epochSecond != null
                && matches(signer.signResponse(status, pathAndQuery, epochSecond, body), signature);
    }

    /** Trả epoch giây nếu đọc được và còn trong cửa sổ, ngược lại {@code null}. */
    private Long fresh(String timestamp) {
        if (timestamp == null || !timestamp.matches("[0-9]{1,12}")) {
            return null;
        }
        long value = Long.parseLong(timestamp);
        long skew = Math.abs(clock.instant().getEpochSecond() - value);
        return skew <= MAX_SKEW.toSeconds() ? value : null;
    }

    private static boolean matches(String expected, String actual) {
        return actual != null
                && MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.US_ASCII),
                        actual.getBytes(StandardCharsets.US_ASCII));
    }
}
