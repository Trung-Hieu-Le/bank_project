package vn.mini.bank.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** TC-32: chính sách mật khẩu (V-PWD). Mật khẩu trong test là chuỗi giả. */
class PasswordPolicyTest {

    @Test
    void validPasswordHasNoViolations() {
        assertThat(PasswordPolicy.violations("Abcdef12")).isEmpty();
    }

    @Test
    void sevenCharactersIsTooShortButEightIsFine() {
        assertThat(PasswordPolicy.violations("Abcde12")).containsExactly(PasswordPolicy.TOO_SHORT);
        assertThat(PasswordPolicy.violations("Abcdef12")).isEmpty();
    }

    @Test
    void lengthIsCountedInCodePointsNotUtf16Units() {
        // 8 code point (mỗi emoji 2 đơn vị UTF-16) + chữ + số: đủ dài nếu đếm đúng
        assertThat(PasswordPolicy.violations("a1" + "😀".repeat(6))).isEmpty();
        // 7 code point
        assertThat(PasswordPolicy.violations("a1" + "😀".repeat(5)))
                .containsExactly(PasswordPolicy.TOO_SHORT);
    }

    @Test
    void limitIsSeventyTwoBytesNotCharacters() {
        String ok72 = "a1" + "b".repeat(70); // 72 byte
        String bad73 = "a1" + "b".repeat(71); // 73 byte
        assertThat(PasswordPolicy.violations(ok72)).isEmpty();
        assertThat(PasswordPolicy.violations(bad73)).containsExactly(PasswordPolicy.TOO_LONG);
        // 36 ký tự 2 byte = 72 byte; thêm 1 ký tự 1 byte = 73 byte dù chỉ có 37 ký tự
        String twoByte = "é".repeat(35) + "a1"; // 35*2 + 2 = 72
        assertThat(PasswordPolicy.violations(twoByte)).isEmpty();
        assertThat(PasswordPolicy.violations(twoByte + "x"))
                .containsExactly(PasswordPolicy.TOO_LONG);
    }

    @Test
    void needsBothLetterAndDigit() {
        assertThat(PasswordPolicy.violations("abcdefgh"))
                .containsExactly(PasswordPolicy.NEEDS_LETTER_AND_DIGIT);
        assertThat(PasswordPolicy.violations("12345678"))
                .containsExactly(PasswordPolicy.NEEDS_LETTER_AND_DIGIT);
        assertThat(PasswordPolicy.violations("!!!!!!!!"))
                .containsExactly(PasswordPolicy.NEEDS_LETTER_AND_DIGIT);
    }

    @Test
    void arabicIndicDigitIsNotADigitForThePolicy() {
        assertThat(PasswordPolicy.violations("abcdefg١"))
                .containsExactly(PasswordPolicy.NEEDS_LETTER_AND_DIGIT);
    }

    @Test
    void passwordIsNotTrimmed() {
        // 6 ký tự + 2 khoảng trắng = 8 code point: không trim nên đủ dài
        assertThat(PasswordPolicy.violations(" abc12  ")).isEmpty();
    }

    @Test
    void multipleViolationsAreAllReported() {
        assertThat(PasswordPolicy.violations("abc"))
                .containsExactlyInAnyOrder(
                        PasswordPolicy.TOO_SHORT, PasswordPolicy.NEEDS_LETTER_AND_DIGIT);
    }
}
