package vn.mini.bank.interbank.application;

import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.interbank.domain.AdminTransferView;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.infra.InterbankEnabled;

/**
 * Tra cứu lệnh cho {@code ADMIN} (FR-14). Vai trò đã được giới hạn ở controller; mỗi lần gọi có
 * audit, kể cả khi không tìm thấy. Không mở transaction: một câu đọc, audit chạy REQUIRES_NEW.
 */
@Service
@InterbankEnabled
public class AdminInterbankQueries {

    private static final String VIEW = "INTERBANK_ADMIN_VIEW";

    private final InterbankRepository transfers;
    private final AuditWriter audit;

    AdminInterbankQueries(InterbankRepository transfers, AuditWriter audit) {
        this.transfers = transfers;
        this.audit = audit;
    }

    public AdminTransferView get(UUID ref, UUID adminId, String clientIp) {
        AdminTransferView view = transfers.findForAdmin(ref).orElse(null);
        if (view == null) {
            // Không đặt interbank_transfer_id: cột này có khóa ngoại tới lệnh có thật.
            audit.recordIndependent(
                    AuditWriter.Event.interbank(
                            VIEW, "FAILURE", adminId, null, clientIp, "NOT_FOUND ref=" + ref));
            throw new InterbankException(InterbankErrorCode.TRANSFER_NOT_FOUND);
        }
        audit.recordIndependent(
                AuditWriter.Event.interbank(VIEW, "SUCCESS", adminId, ref, clientIp, null));
        return view;
    }
}
