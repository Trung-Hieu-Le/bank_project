package vn.mini.bank.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import vn.mini.bank.common.money.Money;

class MoneyTest {

    @Test
    void vndHasScaleZeroAndEqualsByValue() {
        assertThat(Money.of("1000", "VND")).isEqualTo(Money.vnd(1000));
        assertThat(Money.of("1000.00", "VND")).isEqualTo(Money.vnd(1000));
        assertThat(Money.vnd(5).amount().scale()).isZero();
    }

    @Test
    void rejectsFractionBeyondCurrencyScale() {
        assertThatThrownBy(() -> Money.of("1000.5", "VND"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void usdKeepsTwoDecimals() {
        assertThat(Money.of("1.5", "USD").amount()).isEqualByComparingTo(new BigDecimal("1.50"));
        assertThat(Money.of("1.5", "USD").amount().scale()).isEqualTo(2);
    }

    @Test
    void arithmeticIsExactAndSameCurrencyOnly() {
        assertThat(Money.vnd(700).plus(Money.vnd(300))).isEqualTo(Money.vnd(1000));
        assertThat(Money.vnd(700).minus(Money.vnd(900)).isPositive()).isFalse();
        assertThatThrownBy(() -> Money.vnd(1).plus(Money.of("1", "USD")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void equalValuesHaveEqualHashAndExponentFormIsAccepted() {
        assertThat(Money.of("1000.00", "VND").hashCode()).isEqualTo(Money.vnd(1000).hashCode());
        assertThat(Money.of("1E+3", "VND")).isEqualTo(Money.vnd(1000));
    }

    @Test
    void allowsNegativeResultsButFlagsThemNotPositive() {
        assertThat(Money.vnd(-5).isPositive()).isFalse();
        assertThat(Money.vnd(0).isPositive()).isFalse();
    }

    @Test
    void comparesByValue() {
        assertThat(Money.vnd(1).compareTo(Money.vnd(2))).isNegative();
    }

    @Test
    void requirePositiveRejectsZeroAndNegative() {
        assertThat(Money.vnd(1).requirePositive()).isEqualTo(Money.vnd(1));
        assertThatThrownBy(() -> Money.vnd(0).requirePositive())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.vnd(-1).requirePositive())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void apiStringIsPlainDecimalWithoutExponent() {
        assertThat(Money.vnd(1_500_000).toApiString()).isEqualTo("1500000");
        assertThat(Money.parseApiVnd("999999999999999").toApiString()).isEqualTo("999999999999999");
    }

    @Test
    void parseApiVndAcceptsOnlyPositiveIntegersUpTo15Digits() {
        for (String bad :
                new String[] {
                    null,
                    "",
                    "0",
                    "01",
                    "+1",
                    "-1",
                    "1.0",
                    "1500000.0",
                    "1e6",
                    " 1",
                    "1 ",
                    "1000000000000000",
                    "abc",
                    "１２"
                }) {
            assertThatThrownBy(() -> Money.parseApiVnd(bad))
                    .as("input %s", bad)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
