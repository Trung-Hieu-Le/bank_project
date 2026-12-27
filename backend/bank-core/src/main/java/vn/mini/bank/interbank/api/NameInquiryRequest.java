package vn.mini.bank.interbank.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

record NameInquiryRequest(
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[A-Z0-9]{3,10}$", message = "PATTERN")
                String bankCode,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[0-9]{6,19}$", message = "PATTERN")
                String accountNumber) {

    @Override
    public String toString() {
        return "NameInquiryRequest[redacted]";
    }
}
