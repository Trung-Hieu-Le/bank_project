package vn.mini.bank.iam.domain;

import java.util.Optional;
import java.util.regex.Pattern;

/** Chuẩn hóa SĐT di động Việt Nam về E.164 (DD V-PHONE): {@code +84} + 9 số. */
public final class PhoneNumber {

    private static final Pattern SEPARATORS = Pattern.compile("[\\s.\\-]");
    private static final Pattern VN_MOBILE = Pattern.compile("^(\\+84|84|0)([35789][0-9]{8})$");

    private PhoneNumber() {}

    /** Trả SĐT E.164 hoặc rỗng nếu đầu vào sai dạng. Không bao giờ ném lỗi. */
    public static Optional<String> normalize(String input) {
        if (input == null || input.length() > IamLimits.PHONE_INPUT_MAX) {
            return Optional.empty();
        }
        var m = VN_MOBILE.matcher(SEPARATORS.matcher(input).replaceAll(""));
        return m.matches() ? Optional.of("+84" + m.group(2)) : Optional.empty();
    }
}
