package vn.mini.bank.iam.domain;

import java.security.SecureRandom;
import java.util.Base64;

/** Sinh refresh token: 32 byte ngẫu nhiên mật mã, base64url không đệm = 43 ký tự (DD V-RT). */
public final class RefreshTokens {

    private static final SecureRandom RANDOM = new SecureRandom();

    private RefreshTokens() {}

    private static final java.util.regex.Pattern FORMAT =
            java.util.regex.Pattern.compile(
                    "[A-Za-z0-9_-]{" + IamLimits.REFRESH_TOKEN_LENGTH + "}");

    /** Đúng định dạng V-RT (43 ký tự base64url); sai thì khỏi tra kho phiên. */
    public static boolean isWellFormed(String token) {
        return token != null && FORMAT.matcher(token).matches();
    }

    public static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
