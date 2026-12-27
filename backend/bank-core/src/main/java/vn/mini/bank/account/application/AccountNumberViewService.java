package vn.mini.bank.account.application;

import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.mini.bank.account.domain.AccountErrorCode;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.account.domain.AccountRepository;
import vn.mini.bank.account.domain.AccountRow;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.logging.Masking;

/**
 * Chủ tài khoản xem số đầy đủ (DD open-account API-03). Không mở transaction: audit chạy
 * transaction riêng và phải ghi xong thì mới trả số (lỗi ghi audit → không trả).
 */
@Service
public class AccountNumberViewService {

    private final AccountRepository accounts;
    private final AuditWriter audit;

    AccountNumberViewService(AccountRepository accounts, AuditWriter audit) {
        this.accounts = accounts;
        this.audit = audit;
    }

    /** Không phải chủ và không tồn tại cho cùng một lỗi; chỉ audit phân biệt hai trường hợp. */
    public String view(UUID accountId, UUID userId, String clientIp) {
        AccountRow row = accounts.findOwned(accountId, userId).orElse(null);
        if (row == null) {
            if (accounts.exists(accountId)) {
                audit.recordIndependent(
                        new AuditWriter.Event(
                                "ACCOUNT_ACCESS_DENIED",
                                "DENIED",
                                userId,
                                null,
                                clientIp,
                                "NUMBER_VIEW"));
            }
            throw new AccountException(AccountErrorCode.ACCOUNT_NOT_FOUND);
        }
        audit.recordIndependent(
                new AuditWriter.Event(
                        "ACCOUNT_NUMBER_VIEW",
                        "SUCCESS",
                        userId,
                        null,
                        clientIp,
                        "account=" + Masking.accountNumber(row.accountNumber())));
        return row.accountNumber();
    }
}
