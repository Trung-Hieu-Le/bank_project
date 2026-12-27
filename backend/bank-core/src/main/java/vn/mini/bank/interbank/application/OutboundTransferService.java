package vn.mini.bank.interbank.application;

import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import vn.mini.bank.account.AccountQueries;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.domain.InterbankTransfer;
import vn.mini.bank.interbank.domain.InterbankTransfer.Status;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankMetrics;
import vn.mini.bank.transfer.PolicyViolationException;
import vn.mini.bank.transfer.TransferPolicy;
import vn.mini.bank.transfer.TransferPolicy.IssuedOtp;

/**
 * UC-02, UC-03, UC-08 cho lệnh đi (DD §3). Không {@code @Transactional}: tra tên và OTP ở ngoài
 * transaction; tiền ở {@link OutboundLedger}.
 */
@Service
@InterbankEnabled
public class OutboundTransferService {

    private static final Logger log = LoggerFactory.getLogger(OutboundTransferService.class);

    private final OutboundLedger money;
    private final InterbankRepository transfers;
    private final AccountQueries accounts;
    private final BeneficiaryDirectory directory;
    private final TransferPolicy policy;
    private final AuditWriter audit;
    private final Clock clock;

    private final InterbankMetrics metrics;

    OutboundTransferService(
            OutboundLedger money,
            InterbankRepository transfers,
            AccountQueries accounts,
            BeneficiaryDirectory directory,
            TransferPolicy policy,
            AuditWriter audit,
            Clock clock,
            InterbankMetrics metrics) {
        this.metrics = metrics;
        this.money = money;
        this.transfers = transfers;
        this.accounts = accounts;
        this.directory = directory;
        this.policy = policy;
        this.audit = audit;
        this.clock = clock;
    }

    public OutboundResult create(CreateOutboundCommand c) {
        return guarded(() -> doCreate(c));
    }

    private OutboundResult doCreate(CreateOutboundCommand c) {
        String hash = RequestFingerprint.of(c);
        var existing = transfers.findByKey(c.principalId(), c.idempotencyKey());
        if (existing.isPresent()) {
            return replay(existing.get(), hash, c);
        }
        policy.checkNotLocked(c.principalId());
        try {
            policy.acquireRateSlot(c.principalId());
        } catch (PolicyViolationException e) {
            if (e.reason() == PolicyViolationException.Reason.RATE_LIMITED) {
                audit.recordIndependent(
                        AuditWriter.Event.interbank(
                                "INTERBANK_RATE_LIMITED",
                                "DENIED",
                                c.principalId(),
                                null,
                                c.clientIp(),
                                null));
            }
            throw e;
        }
        requireOwnSource(c);
        String name = directory.accountName(c.bankCode(), c.accountNumber());

        UUID id = UUID.randomUUID();
        // Quá hạn mức lệnh thì không phát OTP, bước ghi sẽ làm FAILED.
        IssuedOtp otp = policy.requiresOtp(c.amount().amount()) ? policy.issueOtp(id) : null;
        InterbankTransfer draft =
                new InterbankTransfer(
                        id,
                        Status.PENDING,
                        c.principalId(),
                        c.sourceAccountId(),
                        c.bankCode(),
                        c.accountNumber(),
                        name,
                        c.amount(),
                        c.note(),
                        c.idempotencyKey(),
                        hash,
                        null,
                        null,
                        otp == null ? null : otp.expiresAt(),
                        clock.instant(),
                        null);
        InterbankTransfer saved = money.create(draft, c.clientIp());
        if (saved == null) {
            discardQuietly(id);
            var winner =
                    transfers
                            .findByKey(c.principalId(), c.idempotencyKey())
                            .orElseThrow(() ->
                                    new InterbankException(InterbankErrorCode.SERVICE_UNAVAILABLE));
            return replay(winner, hash, c);
        }
        boolean waiting = saved.status() == Status.PENDING_OTP;
        if (!waiting && otp != null) {
            discardQuietly(id);
        }
        return new OutboundResult(saved, false, waiting && otp != null ? otp.code() : null);
    }

    public OutboundResult confirm(UUID userId, UUID ref, String otp, String clientIp) {
        return guarded(() -> {
            InterbankTransfer current = owned(userId, ref, clientIp);
            if (current.status() != Status.PENDING_OTP) {
                return OutboundResult.of(current);
            }
            policy.checkNotLocked(userId);
            InterbankTransfer done;
            try {
                done = money.confirm(userId, ref, otp, clientIp);
            } catch (PolicyViolationException e) {
                auditOtpFailure(userId, ref, clientIp, e);
                throw e;
            }
            if (done.status() == Status.PENDING) {
                discardQuietly(ref);
            }
            return OutboundResult.of(done);
        });
    }

    public InterbankTransfer get(UUID userId, UUID ref, String clientIp) {
        return guarded(() -> owned(userId, ref, clientIp));
    }

    private InterbankTransfer owned(UUID userId, UUID ref, String clientIp) {
        InterbankTransfer t =
                transfers
                        .findById(ref)
                        .orElseThrow(() ->
                                new InterbankException(InterbankErrorCode.TRANSFER_NOT_FOUND));
        if (!t.initiatorUserId().equals(userId)) {
            metrics.security(InterbankMetrics.ACCESS_DENIED);
            audit.recordIndependent(
                    AuditWriter.Event.interbank(
                            "INTERBANK_ACCESS_DENIED", "DENIED", userId, ref, clientIp, null));
            throw new InterbankException(InterbankErrorCode.TRANSFER_NOT_FOUND);
        }
        return t;
    }

    private void requireOwnSource(CreateOutboundCommand c) {
        if (accounts.findOwned(c.sourceAccountId(), c.principalId())
                .filter(a -> !a.system())
                .isPresent()) {
            return;
        }
        if (accounts.exists(c.sourceAccountId())) {
            metrics.security(InterbankMetrics.ACCESS_DENIED);
            audit.recordIndependent(
                    AuditWriter.Event.interbank(
                            "INTERBANK_ACCESS_DENIED",
                            "DENIED",
                            c.principalId(),
                            null,
                            c.clientIp(),
                            "SOURCE_ACCOUNT"));
        }
        throw new InterbankException(InterbankErrorCode.ACCOUNT_NOT_FOUND);
    }

    private OutboundResult replay(InterbankTransfer t, String hash, CreateOutboundCommand c) {
        if (!t.requestHash().equals(hash)) {
            audit.recordIndependent(
                    AuditWriter.Event.interbank(
                            "INTERBANK_IDEMPOTENCY_MISMATCH",
                            "DENIED",
                            c.principalId(),
                            null,
                            c.clientIp(),
                            null));
            throw new InterbankException(InterbankErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        return new OutboundResult(t, true, null);
    }

    private void auditOtpFailure(
            UUID userId, UUID ref, String clientIp, PolicyViolationException e) {
        boolean locked = e.reason() == PolicyViolationException.Reason.TRANSFER_LOCKED;
        if (!locked && e.reason() != PolicyViolationException.Reason.OTP_INVALID) {
            return;
        }
        audit.recordIndependent(
                AuditWriter.Event.interbank(
                        locked ? "INTERBANK_LOCKED" : "INTERBANK_OTP_WRONG",
                        locked ? "DENIED" : "FAILURE",
                        userId,
                        ref,
                        clientIp,
                        null));
    }

    private void discardQuietly(UUID ref) {
        try {
            policy.discardOtp(ref);
        } catch (RuntimeException e) {
            log.warn("otp cleanup failed: {}", e.getClass().getSimpleName());
        }
    }

    /** Lỗi tạm (DB, lock timeout): đã rollback, trả 503 để client thử lại cùng key. */
    private static <T> T guarded(Supplier<T> op) {
        try {
            return op.get();
        } catch (InterbankException | PolicyViolationException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("interbank request failed: {}", e.getClass().getSimpleName());
            throw new InterbankException(InterbankErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
