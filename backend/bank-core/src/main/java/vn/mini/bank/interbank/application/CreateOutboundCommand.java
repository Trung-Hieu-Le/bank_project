package vn.mini.bank.interbank.application;

import java.util.UUID;
import vn.mini.bank.common.money.Money;

public record CreateOutboundCommand(
        UUID principalId,
        String idempotencyKey,
        UUID sourceAccountId,
        String bankCode,
        String accountNumber,
        Money amount,
        String note,
        String clientIp) {

    @Override
    public String toString() {
        return "CreateOutboundCommand[redacted]";
    }
}
