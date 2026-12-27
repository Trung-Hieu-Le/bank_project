package vn.mini.bank.common.money;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Giá trị tiền (ADR-0001): {@link BigDecimal} kèm tiền tệ, scale phải đúng số chữ số thập phân của
 * tiền tệ (VND = 0). Không có cách tạo từ {@code double}. So sánh bằng {@code compareTo}; {@code
 * equals} cũng so theo giá trị vì scale đã được chuẩn hóa.
 */
public record Money(BigDecimal amount, Currency currency) implements Comparable<Money> {

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        int digits = currency.getDefaultFractionDigits();
        if (digits < 0) {
            throw new IllegalArgumentException("currency has no fixed scale: " + currency);
        }
        if (amount.scale() > digits && amount.stripTrailingZeros().scale() > digits) {
            throw new IllegalArgumentException("scale exceeds " + digits + " for " + currency);
        }
        amount = amount.setScale(digits);
    }

    public static Money of(String amount, String currencyCode) {
        return new Money(new BigDecimal(amount), Currency.getInstance(currencyCode));
    }

    public static Money vnd(long amount) {
        return new Money(BigDecimal.valueOf(amount), Currency.getInstance("VND"));
    }

    /**
     * Số tiền VND từ API (DD §3.1): số nguyên dương, tối đa 15 chữ số, không dấu/số mũ/số 0 đầu.
     */
    private static final Pattern API_VND = Pattern.compile("^[1-9][0-9]{0,14}$");

    public static Money parseApiVnd(String raw) {
        if (raw == null || !API_VND.matcher(raw).matches()) {
            throw new IllegalArgumentException("invalid VND amount");
        }
        return new Money(new BigDecimal(raw), Currency.getInstance("VND"));
    }

    /** Trả chính nó nếu > 0, ngược lại ném {@link IllegalArgumentException}. */
    public Money requirePositive() {
        if (!isPositive()) {
            throw new IllegalArgumentException("amount must be positive");
        }
        return this;
    }

    /** Dạng chuỗi dùng trong JSON/API (ADR-0001: số tiền luôn là chuỗi, không dùng số JSON). */
    public String toApiString() {
        return amount.toPlainString();
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    public boolean isPositive() {
        return amount.signum() > 0;
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return amount.compareTo(other.amount);
    }

    private void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(
                    "currency mismatch: " + currency + " vs " + other.currency);
        }
    }

    @Override
    public String toString() {
        return amount.toPlainString() + " " + currency.getCurrencyCode();
    }
}
