package vn.mini.bank.interbank.infra;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Cấu hình interbank (DD §8) cho {@code bank-core}. */
@ConfigurationProperties("interbank")
public record InterbankProperties(
        String gatewayUrl,
        String internalHmacKey,
        @DefaultValue("10") int requeryMax,
        @DefaultValue("10") int inquiryRateLimitPerMinute,
        @DefaultValue("500000000") BigDecimal inboundMaxPerTxn,
        @DefaultValue List<Bank> banks) {

    /** Ngân hàng nhận (dữ liệu giả, FR-01); phải khớp danh sách của {@code napas-simulator}. */
    public record Bank(String code, String name) {}

    public InterbankProperties {
        if (requeryMax < 1) {
            throw new IllegalArgumentException("interbank.requery-max must be at least 1");
        }
        if (inquiryRateLimitPerMinute < 1) {
            throw new IllegalArgumentException(
                    "interbank.inquiry-rate-limit-per-minute must be at least 1");
        }
        if (inboundMaxPerTxn.signum() <= 0) {
            throw new IllegalArgumentException("interbank.inbound-max-per-txn must be positive");
        }
        banks = List.copyOf(banks);
    }

    @Override
    public String toString() {
        return "InterbankProperties[redacted]";
    }
}
