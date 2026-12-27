package vn.mini.bank.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** TC-125 (phần unit): họ tên hiển thị (V-NAME). */
class DisplayNameTest {

    @Test
    void nullAndBlankBecomeNull() {
        assertThat(DisplayName.normalize(null)).isNull();
        assertThat(DisplayName.normalize("")).isNull();
        assertThat(DisplayName.normalize("   \t ")).isNull();
        assertThat(DisplayName.violation("   ")).isNull();
    }

    @Test
    void isTrimmed() {
        assertThat(DisplayName.normalize("  Nguyen Van A ")).isEqualTo("Nguyen Van A");
    }

    @Test
    void limitIsOneHundredCodePoints() {
        assertThat(DisplayName.violation("a".repeat(100))).isNull();
        assertThat(DisplayName.violation("a".repeat(101))).isEqualTo(DisplayName.TOO_LONG);
        // 100 emoji = 200 đơn vị UTF-16 nhưng vẫn là 100 code point
        assertThat(DisplayName.violation("😀".repeat(100))).isNull();
        assertThat(DisplayName.violation("😀".repeat(101))).isEqualTo(DisplayName.TOO_LONG);
    }

    @Test
    void controlCharactersAreRejected() {
        assertThat(DisplayName.violation("a\nb")).isEqualTo(DisplayName.INVALID_CHARS);
        assertThat(DisplayName.violation("a\u0000b")).isEqualTo(DisplayName.INVALID_CHARS);
        assertThat(DisplayName.violation("Nguyễn Văn A")).isNull();
    }
}
