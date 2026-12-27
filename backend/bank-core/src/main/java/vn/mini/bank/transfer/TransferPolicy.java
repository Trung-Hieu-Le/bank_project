package vn.mini.bank.transfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Quy tắc chuyển tiền dùng chung giữa chuyển nội bộ và liên ngân hàng (interbank FR-03, FR-04):
 * khóa OTP, rate limit, OTP, hạn mức lệnh và hạn mức ngày tính gộp. Lỗi → {@link
 * PolicyViolationException}.
 */
public interface TransferPolicy {

    /** {@code code} chỉ khác null khi cấu hình cho lộ OTP (demo/test). */
    record IssuedOtp(Instant expiresAt, String code) {
        @Override
        public String toString() {
            return "IssuedOtp[expiresAt=%s]".formatted(expiresAt);
        }
    }

    enum OtpCheck {
        OK,
        EXPIRED
    }

    void checkNotLocked(UUID userId);

    void acquireRateSlot(UUID userId);

    /** Từ ngưỡng OTP và không quá hạn mức lệnh (quá hạn mức thì từ chối luôn, không phát OTP). */
    boolean requiresOtp(BigDecimal amount);

    boolean exceedsPerTransfer(BigDecimal amount);

    boolean exceedsDaily(BigDecimal usedToday, BigDecimal amount);

    /** Sinh OTP và lưu HMAC theo {@code ref}. */
    IssuedOtp issueOtp(UUID ref);

    /**
     * Đếm lượt thử trước khi so. Đúng: xóa bộ đếm, trả {@code OK}. Hết hạn: {@code EXPIRED}. Sai:
     * ném {@code OTP_INVALID}, hoặc {@code TRANSFER_LOCKED} nếu là lượt cuối.
     */
    OtpCheck verifyOtp(UUID userId, UUID ref, String otp, Instant expiresAt);

    void discardOtp(UUID ref);

    /** Ngày tính hạn mức theo giờ ngân hàng. */
    LocalDate today();

    /** Đặt timeout cho transaction hiện tại như đường tiền nội bộ. */
    void applyTransactionTimeouts();

    /** Khóa dòng hạn mức ngày; cần transaction của người gọi, gọi TRƯỚC khi khóa tài khoản. */
    BigDecimal lockDailyUsage(UUID userId, LocalDate date);

    void addDailyUsage(UUID userId, LocalDate date, BigDecimal amount);

    /** Trả lại hạn mức của đúng ngày đã tính (khi hoàn tiền). */
    void refundDailyUsage(UUID userId, LocalDate date, BigDecimal amount);
}
