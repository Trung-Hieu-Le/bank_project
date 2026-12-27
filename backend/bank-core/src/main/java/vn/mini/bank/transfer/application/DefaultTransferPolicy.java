package vn.mini.bank.transfer.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import vn.mini.bank.transfer.PolicyViolationException;
import vn.mini.bank.transfer.PolicyViolationException.Reason;
import vn.mini.bank.transfer.TransferPolicy;
import vn.mini.bank.transfer.domain.DailyUsageRepository;
import vn.mini.bank.transfer.domain.OtpStore;
import vn.mini.bank.transfer.domain.TransactionGuards;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferGuard;
import vn.mini.bank.transfer.domain.TransferLimits;

/** Bọc đúng các thành phần mà chuyển nội bộ đang dùng, để hai luồng không lệch nhau. */
@Service
class DefaultTransferPolicy implements TransferPolicy {

    private final TransferGuard guard;
    private final OtpStore otpStore;
    private final OtpService otpService;
    private final OtpSettings otpSettings;
    private final TransferLimits limits;
    private final TransferSettings settings;
    private final DailyUsageRepository dailyUsage;
    private final TransactionGuards guards;
    private final Clock clock;

    DefaultTransferPolicy(
            TransferGuard guard,
            OtpStore otpStore,
            OtpService otpService,
            OtpSettings otpSettings,
            TransferLimits limits,
            TransferSettings settings,
            DailyUsageRepository dailyUsage,
            TransactionGuards guards,
            Clock clock) {
        this.guard = guard;
        this.otpStore = otpStore;
        this.otpService = otpService;
        this.otpSettings = otpSettings;
        this.limits = limits;
        this.settings = settings;
        this.dailyUsage = dailyUsage;
        this.guards = guards;
        this.clock = clock;
    }

    @Override
    public void checkNotLocked(UUID userId) {
        translate(() -> {
            guard.checkNotLocked(userId);
            return null;
        });
    }

    @Override
    public void acquireRateSlot(UUID userId) {
        translate(() -> {
            guard.acquireRateSlot(userId);
            return null;
        });
    }

    @Override
    public boolean requiresOtp(BigDecimal amount) {
        return amount.compareTo(BigDecimal.valueOf(limits.otpThreshold())) >= 0
                && !exceedsPerTransfer(amount);
    }

    @Override
    public boolean exceedsPerTransfer(BigDecimal amount) {
        return amount.compareTo(BigDecimal.valueOf(limits.maxPerTransfer())) > 0;
    }

    @Override
    public boolean exceedsDaily(BigDecimal usedToday, BigDecimal amount) {
        return usedToday.add(amount).compareTo(BigDecimal.valueOf(limits.maxPerDay())) > 0;
    }

    @Override
    public IssuedOtp issueOtp(UUID ref) {
        String code = otpService.generate();
        return translate(() -> {
            otpStore.put(ref, otpService.hmac(ref, code), otpSettings.ttl());
            return new IssuedOtp(
                    clock.instant().plus(otpSettings.ttl()), otpSettings.expose() ? code : null);
        });
    }

    @Override
    public OtpCheck verifyOtp(UUID userId, UUID ref, String otp, Instant expiresAt) {
        return translate(() -> {
            int attempt = guard.acquireOtpAttempt(userId);
            var stored = otpStore.get(ref);
            if (stored.isEmpty() || !expiresAt.isAfter(clock.instant())) {
                return OtpCheck.EXPIRED;
            }
            if (!otpService.matches(ref, otp, stored.get())) {
                if (attempt >= otpSettings.maxFails()) {
                    throw new PolicyViolationException(
                            Reason.TRANSFER_LOCKED, otpSettings.lock().toSeconds());
                }
                throw new PolicyViolationException(Reason.OTP_INVALID, 0);
            }
            guard.clearOtpFailures(userId);
            return OtpCheck.OK;
        });
    }

    @Override
    public void discardOtp(UUID ref) {
        translate(() -> {
            otpStore.delete(ref);
            return null;
        });
    }

    @Override
    public LocalDate today() {
        return LocalDate.now(clock.withZone(settings.zone()));
    }

    @Override
    public void applyTransactionTimeouts() {
        guards.applyTimeouts();
    }

    @Override
    public BigDecimal lockDailyUsage(UUID userId, LocalDate date) {
        return dailyUsage.lockAndGet(userId, date);
    }

    @Override
    public void addDailyUsage(UUID userId, LocalDate date, BigDecimal amount) {
        dailyUsage.add(userId, date, amount);
    }

    @Override
    public void refundDailyUsage(UUID userId, LocalDate date, BigDecimal amount) {
        dailyUsage.lockAndGet(userId, date);
        dailyUsage.add(userId, date, amount.negate());
    }

    /** Guard và kho OTP ném lỗi của chuyển nội bộ; đổi sang lỗi công khai. */
    private static <T> T translate(Supplier<T> op) {
        try {
            return op.get();
        } catch (TransferException e) {
            Reason reason =
                    switch (e.code()) {
                        case TRANSFER_LOCKED -> Reason.TRANSFER_LOCKED;
                        case RATE_LIMITED -> Reason.RATE_LIMITED;
                        default -> Reason.SERVICE_UNAVAILABLE;
                    };
            throw new PolicyViolationException(reason, e.retryAfterSeconds());
        }
    }
}
