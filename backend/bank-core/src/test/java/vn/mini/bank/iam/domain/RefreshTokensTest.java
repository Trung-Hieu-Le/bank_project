package vn.mini.bank.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Refresh token: đúng định dạng V-RT, không trùng; SHA-256 đúng vector chuẩn. */
class RefreshTokensTest {

    @Test
    void tokensAre43Base64UrlCharactersAndUnique() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2_000; i++) {
            String t = RefreshTokens.generate();
            assertThat(t).hasSize(IamLimits.REFRESH_TOKEN_LENGTH).matches("^[A-Za-z0-9_-]{43}$");
            assertThat(seen.add(t)).as("trùng token").isTrue();
        }
    }

    @Test
    void sha256MatchesKnownVector() {
        // Vector chuẩn FIPS 180: SHA-256("abc")
        assertThat(Sha256.hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
