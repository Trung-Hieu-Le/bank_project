package vn.mini.bank.ledger;

import java.util.List;
import java.util.UUID;
import vn.mini.bank.common.money.Money;

/**
 * API công khai ghi bút toán. Chạy trong transaction của người gọi ({@code MANDATORY}); không tự
 * commit. Bút toán bất biến, cân bằng được DB kiểm lại lúc commit (DD §5.1).
 */
public interface LedgerPosting {

    enum Direction {
        DEBIT,
        CREDIT
    }

    /** Bút toán gốc hoặc bút toán đảo (chỉ lệnh liên ngân hàng có đảo). */
    enum PostingKind {
        ORIGINAL,
        REVERSAL
    }

    record Entry(UUID accountId, Direction direction, Money amount) {}

    /**
     * Ghi các bút toán của một lệnh: tổng nợ = tổng có, cùng một tiền tệ, số tiền dương.
     *
     * @throws IllegalArgumentException nếu danh sách rỗng, không cân bằng, lẫn tiền tệ hoặc số tiền
     *     không dương (lỗi lập trình, không phải lỗi nghiệp vụ)
     */
    void post(UUID transferId, List<Entry> entries);

    /**
     * Như {@link #post} nhưng cho lệnh liên ngân hàng. Mỗi lệnh ghi được tối đa một lần cho mỗi
     * {@code kind} và mỗi chiều (DB chặn), nên không thể hoàn tiền hai lần.
     */
    void postInterbank(UUID interbankTransferId, PostingKind kind, List<Entry> entries);
}
