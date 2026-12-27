package vn.mini.bank.interbank.application;

import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InquiryRateLimiter;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.transfer.PolicyViolationException;

/** FR-02: tra tên người nhận. Rate limit theo người dùng trước khi gọi ra ngoài. */
@Service
@InterbankEnabled
public class NameInquiry {

    private final InquiryRateLimiter limiter;
    private final BeneficiaryDirectory directory;
    private final AuditWriter audit;

    NameInquiry(InquiryRateLimiter limiter, BeneficiaryDirectory directory, AuditWriter audit) {
        this.limiter = limiter;
        this.directory = directory;
        this.audit = audit;
    }

    public String accountName(UUID userId, String bankCode, String accountNumber, String clientIp) {
        try {
            limiter.acquire(userId);
        } catch (PolicyViolationException e) {
            if (e.reason() == PolicyViolationException.Reason.RATE_LIMITED) {
                audit.recordIndependent(
                        AuditWriter.Event.interbank(
                                "INTERBANK_RATE_LIMITED",
                                "DENIED",
                                userId,
                                null,
                                clientIp,
                                "NAME_INQUIRY"));
            }
            throw e;
        }
        return directory.accountName(bankCode, accountNumber);
    }
}
