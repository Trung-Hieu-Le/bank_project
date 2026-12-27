package vn.mini.bank.transfer.application;

import java.util.UUID;
import vn.mini.bank.common.money.Money;

/**
 * Lệnh đã được đặt chỗ idempotency, sẵn sàng thực thi tiền. {@code destinationAccountId} có thể
 * null.
 */
record CreateTransfer(
        UUID transferId,
        UUID initiatorUserId,
        UUID sourceAccountId,
        UUID destinationAccountId,
        String destinationNumber,
        Money amount,
        String note,
        UUID attemptId,
        String idempotencyKey,
        String clientIp) {}
