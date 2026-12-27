package vn.mini.bank.common.signature;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Ký HMAC-SHA256 cho request và response giữa các service (DD interbank §2). Chuỗi ký gồm: dòng đầu
 * (method hoặc HTTP status), {@code PATH?QUERY}, epoch giây và SHA-256 của thân, cách nhau bằng
 * {@code \n}. {@code pathAndQuery} phải đúng như trên đường truyền; không có query thì không có dấu
 * {@code ?}.
 */
public final class HmacSigner {

    public static final String TIMESTAMP_HEADER = "X-Timestamp";
    public static final String SIGNATURE_HEADER = "X-Signature";

    private static final String ALGORITHM = "HmacSHA256";
    private static final int MIN_KEY_BYTES = 32;

    private final SecretKeySpec key;

    /** Khóa thiếu hoặc ngắn hơn 32 byte thì ném lỗi để ứng dụng không khởi động. */
    public HmacSigner(String secret) {
        byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_KEY_BYTES) {
            throw new IllegalStateException("HMAC key must be at least 32 bytes");
        }
        this.key = new SecretKeySpec(bytes, ALGORITHM);
    }

    public String signRequest(String method, String pathAndQuery, long epochSecond, byte[] body) {
        return sign(method, pathAndQuery, epochSecond, body);
    }

    public String signResponse(int status, String pathAndQuery, long epochSecond, byte[] body) {
        return sign(Integer.toString(status), pathAndQuery, epochSecond, body);
    }

    private String sign(String firstLine, String pathAndQuery, long epochSecond, byte[] body) {
        try {
            HexFormat hex = HexFormat.of();
            String bodyHash = hex.formatHex(MessageDigest.getInstance("SHA-256").digest(body));
            String canonical =
                    String.join(
                            "\n", firstLine, pathAndQuery, Long.toString(epochSecond), bodyHash);
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return hex.formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }
}
