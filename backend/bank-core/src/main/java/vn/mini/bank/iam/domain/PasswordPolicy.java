package vn.mini.bank.iam.domain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Chính sách mật khẩu (DD V-PWD). Không trim; không bao giờ đưa mật khẩu vào thông báo lỗi. */
public final class PasswordPolicy {

    public static final String TOO_SHORT = "PASSWORD_TOO_SHORT";
    public static final String TOO_LONG = "PASSWORD_TOO_LONG";
    public static final String NEEDS_LETTER_AND_DIGIT = "PASSWORD_NEEDS_LETTER_AND_DIGIT";

    private PasswordPolicy() {}

    /** Danh sách mã quy tắc bị vi phạm; rỗng nghĩa là hợp lệ. */
    public static List<String> violations(String password) {
        List<String> out = new ArrayList<>();
        if (password.codePointCount(0, password.length()) < IamLimits.PASSWORD_MIN_CHARS) {
            out.add(TOO_SHORT);
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > IamLimits.PASSWORD_MAX_BYTES) {
            out.add(TOO_LONG);
        }
        boolean letter = password.codePoints().anyMatch(Character::isLetter);
        boolean digit = password.chars().anyMatch(c -> c >= '0' && c <= '9');
        if (!letter || !digit) {
            out.add(NEEDS_LETTER_AND_DIGIT);
        }
        return out;
    }
}
