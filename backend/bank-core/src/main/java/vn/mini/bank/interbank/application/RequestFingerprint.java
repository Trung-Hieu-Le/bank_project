package vn.mini.bank.interbank.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** SHA-256 có tiền tố độ dài của nội dung lệnh liên ngân hàng (DD §6.1). Không gồm OTP. */
final class RequestFingerprint {

    private RequestFingerprint() {}

    static String of(CreateOutboundCommand c) {
        var text = new StringBuilder();
        for (String value :
                new String[] {
                    "INTERBANK",
                    c.bankCode(),
                    c.sourceAccountId().toString(),
                    c.accountNumber(),
                    c.amount().toApiString(),
                    c.note() == null ? "" : c.note().strip()
                }) {
            text.append(value.length()).append(':').append(value).append('|');
        }
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
