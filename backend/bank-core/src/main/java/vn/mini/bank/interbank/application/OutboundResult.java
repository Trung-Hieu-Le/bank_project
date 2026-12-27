package vn.mini.bank.interbank.application;

import vn.mini.bank.interbank.domain.InterbankTransfer;

/** {@code otp} chỉ khác null ở demo/test, ngay sau khi phát. */
public record OutboundResult(InterbankTransfer transfer, boolean replayed, String otp) {

    static OutboundResult of(InterbankTransfer t) {
        return new OutboundResult(t, false, null);
    }

    @Override
    public String toString() {
        return "OutboundResult[%s, replayed=%s]".formatted(transfer, replayed);
    }
}
