package vn.mini.bank.interbank.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

record CreateInterbankRequest(
        @NotNull(message = "REQUIRED") UUID sourceAccountId,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[A-Z0-9]{3,10}$", message = "PATTERN")
                String bankCode,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[0-9]{6,19}$", message = "PATTERN")
                String accountNumber,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[1-9][0-9]{0,14}$", message = "PATTERN")
                String amount,
        @Size(max = 140, message = "TOO_LONG") String note) {}
