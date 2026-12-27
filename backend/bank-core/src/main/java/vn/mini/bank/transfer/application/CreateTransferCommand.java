package vn.mini.bank.transfer.application;

import java.util.UUID;
import vn.mini.bank.common.money.Money;

/** Đầu vào đã validate cú pháp ở tầng api. {@code principalId} = {@code sub} của JWT. */
public record CreateTransferCommand(
        UUID principalId,
        String idempotencyKey,
        UUID sourceAccountId,
        String destinationNumber,
        Money amount,
        String note,
        String clientIp) {}
