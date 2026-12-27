package vn.mini.bank.interbank.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Đọc cho đối soát và ghi vào bảng điểm lệch. Không có phương thức nào đổi tiền hay trạng thái
 * lệnh.
 */
public interface ReconciliationRepository {

    record Order(
            UUID id,
            String direction,
            String status,
            String errorCode,
            String bankCode,
            String partnerTxnId,
            BigDecimal amount,
            boolean manualReview,
            Instant createdAt) {}

    /**
     * @param balance số dư tài khoản bù trừ
     * @param expected tổng lệnh đi có bút toán chưa đảo trừ tổng lệnh đến {@code COMPLETED}
     */
    record Clearing(BigDecimal balance, BigDecimal expected) {}

    /**
     * Điểm lệch còn mở cần so lại (không gồm số dư bù trừ).
     *
     * @param transferId lệnh phía ngân hàng, {@code null} nếu ngân hàng không có lệnh
     * @param orderCreatedAt thời điểm tạo lệnh đó
     * @param statementDay ngày của dòng sao kê, nếu đã ghi
     */
    record OpenRef(
            String key,
            UUID transferId,
            Instant orderCreatedAt,
            LocalDate statementDay,
            Instant foundAt) {}

    List<Order> ordersCreatedFrom(Instant from);

    List<Order> ordersByIds(Collection<UUID> ids);

    List<OpenRef> openRefs();

    /** Ngày cũ nhất còn phải so; rỗng khi chưa chạy lần nào. */
    Optional<LocalDate> compareFrom();

    /** Đã so xong: lần sau chỉ cần từ {@code day}. */
    void advanceCompareFrom(LocalDate day);

    /** Không lấy được sao kê: giữ ngày cũ nhất còn thiếu. */
    void holdCompareFrom(LocalDate day);

    List<Order> outboundByIds(Collection<UUID> ids);

    /** Lệnh đến theo mã giao dịch đối tác, chưa lọc ngân hàng gửi. */
    List<Order> inboundByPartnerTxnIds(Collection<String> partnerTxnIds);

    Clearing clearing(UUID clearingAccountId);

    /** Khóa của các điểm lệch còn mở. */
    Set<String> openKeys();

    /** {@code false} nếu (loại, khóa) đang còn mở: không ghi thêm. */
    boolean insertIfNew(ReconciliationItem item, LocalDate statementDay);

    /** Đóng các dòng còn mở của khóa này, trừ loại {@code keep} (null = đóng hết). */
    void resolve(String key, ReconciliationItem.Type keep, Instant at);

    /** Dòng còn mở, mới nhất trước. */
    List<ReconciliationItem> openItems(long offset, int limit);
}
