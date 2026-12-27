package vn.mini.bank.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import vn.mini.bank.common.logging.Masking;

class MaskingTest {

    @Test
    void masksE164PhoneKeepingLastFour() {
        assertThat(Masking.phone("+84900000001")).isEqualTo("+84*****0001");
    }

    @Test
    void neverReturnsOtherPhoneInputVerbatim() {
        assertThat(Masking.phone("0900000001")).isEqualTo("***0001");
        assertThat(Masking.phone("abc")).isEqualTo("***");
        assertThat(Masking.phone("")).isEqualTo("***");
        assertThat(Masking.phone(null)).isNull();
    }

    @Test
    void sanitizeRemovesControlCharactersIncludingNewlines() {
        assertThat(Masking.sanitize("a\nb\r\tc\u0000d e", 100)).isEqualTo("abcde");
    }

    @Test
    void sanitizeTruncatesByCodePoint() {
        String smile = "😀"; // một code point, hai char
        assertThat(Masking.sanitize(smile.repeat(5), 3)).isEqualTo(smile.repeat(3));
        assertThat(Masking.sanitize("abcdef", 3)).isEqualTo("abc");
        assertThat(Masking.sanitize(null, 3)).isNull();
    }

    @org.junit.jupiter.api.Test
    void accountNumberKeepsOnlyLastFour() {
        org.assertj.core.api.Assertions.assertThat(Masking.accountNumber("000000000002"))
                .isEqualTo("********0002");
        org.assertj.core.api.Assertions.assertThat(Masking.accountNumber("123")).isEqualTo("****");
        org.assertj.core.api.Assertions.assertThat(Masking.accountNumber(null)).isNull();
    }
}
