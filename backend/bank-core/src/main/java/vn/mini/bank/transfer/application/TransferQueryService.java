package vn.mini.bank.transfer.application;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.ledger.LedgerQueries;
import vn.mini.bank.ledger.LedgerQueries.HistoryEntry;
import vn.mini.bank.transfer.domain.Transfer;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferRepository;

/** Đọc lệnh và lịch sử. Mọi truy vấn gắn với người gọi: không phải chủ → 404 (S01). */
@Service
public class TransferQueryService {

    /** Một trang lịch sử; lấy {@code size + 1} dòng để biết còn trang sau. */
    public record HistoryPage(List<HistoryEntry> items, int page, int size, boolean hasNext) {}

    private final TransferRepository transfers;
    private final AccountQueries accounts;
    private final LedgerQueries ledger;
    private final AuditWriter audit;

    TransferQueryService(
            TransferRepository transfers,
            AccountQueries accounts,
            LedgerQueries ledger,
            AuditWriter audit) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.ledger = ledger;
        this.audit = audit;
    }

    /**
     * Không mở transaction: chỉ có một câu đọc, và audit chạy REQUIRES_NEW. Giữ transaction ở đây
     * sẽ chiếm hai kết nối cùng lúc và có thể làm cạn pool (DD §6.1).
     */
    public TransferView get(UUID ref, UUID userId, String clientIp) {
        Transfer t = transfers.findById(ref).orElse(null);
        if (t == null) {
            throw new TransferException(TransferErrorCode.TRANSFER_NOT_FOUND);
        }
        if (!userId.equals(t.initiatorUserId())) {
            // Lệnh có thật nhưng của người khác: trả y hệt "không tồn tại", chỉ khác ở audit.
            audit.recordIndependent(
                    new AuditWriter.Event(
                            "TRANSFER_ACCESS_DENIED", "DENIED", userId, ref, clientIp, null));
            throw new TransferException(TransferErrorCode.TRANSFER_NOT_FOUND);
        }
        return TransferView.from(t);
    }

    /** API-05: không kiểm chủ (đã giới hạn ADMIN ở controller); audit cả khi không tìm thấy. */
    public TransferView adminGet(UUID ref, UUID adminId, String clientIp) {
        Transfer t = transfers.findById(ref).orElse(null);
        if (t == null) {
            // Không đặt transfer_id: cột này có khóa ngoại tới lệnh có thật.
            audit.recordIndependent(
                    new AuditWriter.Event(
                            "TRANSFER_ADMIN_VIEW",
                            "FAILURE",
                            adminId,
                            null,
                            clientIp,
                            "NOT_FOUND ref=" + ref));
            throw new TransferException(TransferErrorCode.TRANSFER_NOT_FOUND);
        }
        audit.recordIndependent(
                new AuditWriter.Event(
                        "TRANSFER_ADMIN_VIEW", "SUCCESS", adminId, ref, clientIp, null));
        return TransferView.from(t);
    }

    /** Không mở transaction ngoài, cùng lý do như {@link #get}. */
    public HistoryPage history(UUID accountId, UUID userId, int page, int size, String clientIp) {
        if (accounts.findOwned(accountId, userId).isEmpty()) {
            if (accounts.exists(accountId)) {
                audit.recordIndependent(
                        new AuditWriter.Event(
                                "TRANSFER_ACCESS_DENIED",
                                "DENIED",
                                userId,
                                null,
                                clientIp,
                                "HISTORY"));
            }
            throw new TransferException(TransferErrorCode.ACCOUNT_NOT_FOUND);
        }
        List<HistoryEntry> rows = ledger.history(accountId, page * size, size + 1);
        boolean hasNext = rows.size() > size;
        return new HistoryPage(hasNext ? rows.subList(0, size) : rows, page, size, hasNext);
    }
}
