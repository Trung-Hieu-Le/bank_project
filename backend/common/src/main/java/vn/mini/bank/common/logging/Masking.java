package vn.mini.bank.common.logging;

import java.util.regex.Pattern;

/** Che và làm sạch dữ liệu trước khi log/audit (rule data-protection, DD iam 9.2). */
public final class Masking {

    private static final Pattern E164_VN = Pattern.compile("^\\+84[0-9]{9}$");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]");

    private Masking() {}

    /**
     * Che SĐT: giữ {@code +84} và 4 số cuối ({@code +84*****0001}). Đầu vào không đúng dạng E.164
     * Việt Nam thì chỉ giữ tối đa 4 chữ số cuối, phần còn lại là {@code ***}; không bao giờ trả
     * nguyên văn.
     */
    public static String phone(String phone) {
        if (phone == null) {
            return null;
        }
        if (E164_VN.matcher(phone).matches()) {
            return "+84*****" + phone.substring(phone.length() - 4);
        }
        String digits = phone.replaceAll("[^0-9]", "");
        return digits.length() >= 8 ? "***" + digits.substring(digits.length() - 4) : "***";
    }

    /**
     * Che số tài khoản: giữ 4 số cuối ({@code ********0002}); không đủ 4 ký tự → {@code ****}.
     * Không bao giờ trả nguyên văn.
     */
    public static String accountNumber(String number) {
        if (number == null) {
            return null;
        }
        return number.length() >= 8
                ? "*".repeat(number.length() - 4) + number.substring(number.length() - 4)
                : "****";
    }

    /**
     * Bỏ ký tự điều khiển (kể cả xuống dòng, U+2028/2029) rồi cắt còn tối đa {@code maxChars} ký tự
     * (tính theo code point, khớp độ dài cột VARCHAR của PostgreSQL).
     */
    public static String sanitize(String value, int maxChars) {
        if (value == null) {
            return null;
        }
        String clean = CONTROL.matcher(value).replaceAll("");
        if (clean.codePointCount(0, clean.length()) <= maxChars) {
            return clean;
        }
        return clean.substring(0, clean.offsetByCodePoints(0, maxChars));
    }
}
