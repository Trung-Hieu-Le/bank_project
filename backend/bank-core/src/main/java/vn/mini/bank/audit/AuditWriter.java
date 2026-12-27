package vn.mini.bank.audit;

import java.util.UUID;

/**
 * API công khai ghi {@code audit_log} (bảng bất biến). {@link #record} dùng transaction của người
 * gọi nên rollback cùng nghiệp vụ; {@link #recordIndependent} dùng transaction riêng cho sự kiện
 * phải còn lại dù nghiệp vụ rollback (lệnh thất bại, từ chối). {@code detail} không chứa PII/OTP,
 * {@code phoneMasked} chỉ nhận SĐT đã che.
 */
public interface AuditWriter {

    /** {@code userId} null = actor {@code SYSTEM}. {@code result}: SUCCESS | FAILURE | DENIED. */
    record Event(
            String eventType,
            String result,
            UUID userId,
            UUID transferId,
            String clientIp,
            String detail,
            String phoneMasked,
            UUID interbankTransferId) {

        public Event(
                String eventType,
                String result,
                UUID userId,
                UUID transferId,
                String clientIp,
                String detail) {
            this(eventType, result, userId, transferId, clientIp, detail, null, null);
        }

        public Event(
                String eventType,
                String result,
                UUID userId,
                UUID transferId,
                String clientIp,
                String detail,
                String phoneMasked) {
            this(eventType, result, userId, transferId, clientIp, detail, phoneMasked, null);
        }

        /** Sự kiện của lệnh liên ngân hàng: id riêng, không đưa vào {@code transferId} (FK). */
        public static Event interbank(
                String eventType,
                String result,
                UUID userId,
                UUID interbankTransferId,
                String clientIp,
                String detail) {
            return new Event(
                    eventType, result, userId, null, clientIp, detail, null, interbankTransferId);
        }
    }

    /** Bắt buộc có transaction của người gọi. */
    void record(Event event);

    /** Transaction riêng, commit ngay. */
    void recordIndependent(Event event);
}
