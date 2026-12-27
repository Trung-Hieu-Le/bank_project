package vn.mini.bank.iam.domain;

import java.util.regex.Pattern;

/** Họ tên hiển thị (DD V-NAME): tùy chọn, trim, 1–100 ký tự, không có ký tự điều khiển. */
public final class DisplayName {

    public static final String TOO_LONG = "DISPLAY_NAME_TOO_LONG";
    public static final String INVALID_CHARS = "DISPLAY_NAME_INVALID_CHARS";

    private static final Pattern CONTROL = Pattern.compile("\\p{Cc}");

    private DisplayName() {}

    /** Giá trị sau trim; rỗng hoặc null → null. */
    public static String normalize(String input) {
        if (input == null) {
            return null;
        }
        String s = input.strip();
        return s.isEmpty() ? null : s;
    }

    /** Mã quy tắc bị vi phạm, hoặc null nếu hợp lệ. */
    public static String violation(String input) {
        String s = normalize(input);
        if (s == null) {
            return null;
        }
        if (s.codePointCount(0, s.length()) > IamLimits.DISPLAY_NAME_MAX) {
            return TOO_LONG;
        }
        return CONTROL.matcher(s).find() ? INVALID_CHARS : null;
    }
}
