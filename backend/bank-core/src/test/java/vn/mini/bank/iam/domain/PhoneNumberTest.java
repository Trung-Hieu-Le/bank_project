package vn.mini.bank.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** TC-30: chuẩn hóa SĐT. Số dùng trong test là số giả. */
class PhoneNumberTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "0900000001",
                "+84900000001",
                "84900000001",
                "84 900 000 001",
                " 090.000-0001 ",
                "+84 900-000-001"
            })
    void allFormsOfTheSameNumberNormalizeToOneValue(String input) {
        assertThat(PhoneNumber.normalize(input)).contains("+84900000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0100000001", "0200000001", "0400000001", "0600000001"})
    void prefixOutsideMobileRangeIsRejected(String input) {
        assertThat(PhoneNumber.normalize(input)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "abc",
                "090000000", // thiếu số
                "09000000012", // thừa số
                "+849000000011",
                "0090000001",
                "+85900000001",
                "09000000a1",
                "0900000001; DROP TABLE app_user",
                "+++84900000001",
                "٠٩٠٠٠٠٠٠٠١" // chữ số Ả Rập, không phải [0-9]
            })
    void malformedInputIsRejected(String input) {
        assertThat(PhoneNumber.normalize(input)).isEmpty();
    }

    @Test
    void nullAndOverlongInputAreRejectedWithoutError() {
        assertThat(PhoneNumber.normalize(null)).isEmpty();
        // dài hơn PHONE_INPUT_MAX trước khi chuẩn hóa dù chỉ toàn khoảng trắng và số hợp lệ
        assertThat(PhoneNumber.normalize("0 9 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 1")).isEmpty();
        assertThat(PhoneNumber.normalize(" ".repeat(10_000) + "0900000001")).isEmpty();
    }

    @Test
    void whitespaceOfAnyKindIsStrippedSoOutputIsAlwaysCleanE164() {
        // V-PHONE bỏ mọi khoảng trắng (kể cả xuống dòng); giá trị lưu không còn ký tự thừa.
        assertThat(PhoneNumber.normalize("0900000001\n")).contains("+84900000001");
        assertThat(PhoneNumber.normalize("\t0900000001\r\n")).contains("+84900000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"3", "5", "7", "8", "9"})
    void everyMobilePrefixIsAccepted(String prefix) {
        assertThat(PhoneNumber.normalize("0" + prefix + "00000001"))
                .contains("+84" + prefix + "00000001");
    }
}
