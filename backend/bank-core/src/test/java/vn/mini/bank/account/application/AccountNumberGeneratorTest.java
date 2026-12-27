package vn.mini.bank.account.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

class AccountNumberGeneratorTest {

    @Test
    void producesTwelveDigitsNotStartingWithZeroAndNotSequential() {
        var g = new AccountNumberGenerator();
        var seen = new HashSet<String>();
        for (int i = 0; i < 2000; i++) {
            String n = g.next();
            assertThat(n).matches("^[1-9][0-9]{11}$");
            seen.add(n);
        }
        assertThat(seen).hasSize(2000);
    }
}
