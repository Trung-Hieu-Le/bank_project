package vn.mini.bank.interbank.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Lệnh đến do gateway chuyển tiếp (INT-02). {@code toString()} che toàn bộ. */
record InboundRequest(
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[A-Z0-9]{3,10}$", message = "PATTERN")
                String bankCode,
        @NotNull(message = "REQUIRED")
                @Pattern(regexp = "^[A-Za-z0-9_-]{1,64}$", message = "PATTERN")
                String partnerTxnId,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[0-9]{6,19}$", message = "PATTERN")
                String accountNumber,
        @NotNull(message = "REQUIRED") @Pattern(regexp = "^[1-9][0-9]{0,14}$", message = "PATTERN")
                String amount,
        @Size(max = 140, message = "TOO_LONG")
                @Pattern(regexp = InboundRequest.PRINTABLE, message = "PATTERN")
                String note,
        @Size(max = 100, message = "TOO_LONG")
                @Pattern(regexp = InboundRequest.PRINTABLE, message = "PATTERN")
                String senderName) {

    static final String PRINTABLE = "^[^\\p{Cc}\\p{Cs}\\p{Zl}\\p{Zp}]*$";

    @Override
    public String toString() {
        return "InboundRequest[redacted]";
    }
}
