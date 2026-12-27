package vn.mini.bank.transfer.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/**
 * SHA-256 (hex) của nội dung lệnh, dạng chuẩn hóa độ dài-trước-giá-trị để hai bộ trường khác nhau
 * không bao giờ cho cùng chuỗi (DD §6.2). Không gồm OTP. {@code amount} phải là dạng chuẩn của
 * {@code Money.toApiString()}.
 */
public final class RequestHash {

    private RequestHash() {}

    public static String of(
            UUID sourceAccountId, String destinationAccountNumber, String amount, String note) {
        StringBuilder sb = new StringBuilder();
        append(sb, sourceAccountId.toString());
        append(sb, destinationAccountNumber);
        append(sb, amount);
        append(sb, note == null ? "" : note.strip());
        try {
            byte[] d =
                    MessageDigest.getInstance("SHA-256")
                            .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void append(StringBuilder sb, String v) {
        sb.append(v.length()).append(':').append(v).append('|');
    }
}
