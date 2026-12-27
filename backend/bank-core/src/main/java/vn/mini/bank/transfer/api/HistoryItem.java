package vn.mini.bank.transfer.api;

import java.time.Instant;
import java.util.UUID;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.ledger.LedgerQueries.HistoryEntry;

/**
 * {@code counterpartyMasked} là số tài khoản đã che; tiền đến từ ngân hàng khác không có số người
 * gửi nên là mã ngân hàng (như thông báo). {@code bankCode} chỉ có ở dòng liên ngân hàng.
 */
record HistoryItem(
        UUID transferRef,
        String direction,
        String counterpartyMasked,
        String amount,
        Instant completedAt,
        String type,
        String status,
        String bankCode,
        String postingKind) {

    static HistoryItem from(HistoryEntry e) {
        String number = e.counterpartyAccountNumber();
        return new HistoryItem(
                e.transferId(),
                e.direction().name(),
                number == null ? e.bankCode() : Masking.accountNumber(number),
                e.amount().toApiString(),
                e.completedAt(),
                e.source().name(),
                e.status(),
                e.bankCode(),
                e.postingKind().name());
    }
}
