package vn.mini.bank.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.mini.bank.iam.application.RegisterCommand;

/** TC-33 (phần log): đối tượng mang bí mật không đưa bí mật vào {@code toString} (hay bị log). */
class SensitiveToStringTest {

    @Test
    void userAccountDoesNotExposeHashOrPhone() {
        var u =
                new UserAccount(
                        UUID.randomUUID(),
                        "+84900000001",
                        "HASH_VALUE_FAKE",
                        Role.CUSTOMER,
                        UserStatus.ACTIVE,
                        "Ten Gia",
                        Instant.now());
        assertThat(u.toString()).doesNotContain("HASH_VALUE_FAKE", "900000001", "Ten Gia");
    }

    @Test
    void registerCommandDoesNotExposePasswordOrPhone() {
        var c = new RegisterCommand("0900000001", "Matkhau123", "Ten Gia");
        assertThat(c.toString()).doesNotContain("Matkhau123", "0900000001", "Ten Gia");
    }
}
