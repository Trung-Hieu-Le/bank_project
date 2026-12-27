package vn.mini.bank.transfer.api;

import java.util.UUID;

/** Thân 422 cho lệnh {@code FAILED}: cùng khung {@code ErrorResponse} kèm {@code transferRef}. */
record FailedTransferBody(
        String code, String message, String correlationId, UUID transferRef, String status) {}
