package vn.mini.bank.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.ledger.LedgerPosting.Direction;
import vn.mini.bank.ledger.LedgerPosting.PostingKind;

/**
 * API công khai chỉ đọc: lịch sử bút toán của một tài khoản. Nội bộ: chỉ lệnh {@code COMPLETED}.
 * Liên ngân hàng: mọi bút toán, gồm lệnh đang {@code PENDING} và bút toán hoàn tiền.
 */
public interface LedgerQueries {

    /** Mới nhất trước. Người gọi phải đã kiểm quyền sở hữu {@code accountId}. */
    List<HistoryEntry> history(UUID accountId, int offset, int limit);

    enum Source {
        INTERNAL,
        INTERBANK
    }

    /**
     * @param counterpartyAccountNumber số tài khoản đối ứng ĐẦY ĐỦ; người gọi chịu trách nhiệm che.
     *     {@code null} với tiền đến từ ngân hàng khác (không biết số người gửi).
     * @param completedAt liên ngân hàng: thời điểm ghi bút toán.
     * @param status trạng thái lệnh.
     * @param bankCode ngân hàng kia; {@code null} với lệnh nội bộ.
     */
    record HistoryEntry(
            UUID transferId,
            Direction direction,
            String counterpartyAccountNumber,
            Money amount,
            Instant completedAt,
            Source source,
            String status,
            String bankCode,
            PostingKind postingKind) {}
}
