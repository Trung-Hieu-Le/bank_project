package vn.mini.bank.transfer.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** Body của {@code POST /transfers} (DD API-01). Trường lạ trong JSON bị bỏ qua. */
record CreateTransferRequest(
        @NotNull(message = "REQUIRED") UUID sourceAccountId,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[0-9]{12}$", message = "PATTERN")
                String destinationAccountNumber,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[1-9][0-9]{0,14}$", message = "PATTERN")
                String amount,
        @Size(max = 140, message = "TOO_LONG") String note) {}
