package vn.mini.bank.transfer.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Hạn mức ngày theo người dùng. {@code lockAndGet} và {@code add} cần transaction của người gọi
 * (khóa dòng).
 */
public interface DailyUsageRepository {

    /** Tạo dòng (0) nếu chưa có rồi khóa {@code FOR UPDATE}; trả số đã dùng. */
    BigDecimal lockAndGet(UUID userId, LocalDate date);

    void add(UUID userId, LocalDate date, BigDecimal amount);

    /** Đọc không khóa, không tạo dòng: chỉ để kiểm sơ bộ. Chưa có dòng = 0. */
    BigDecimal used(UUID userId, LocalDate date);
}
