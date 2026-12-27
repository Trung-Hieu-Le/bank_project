package vn.mini.bank.interbank.application;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.error.PermanentFailureException;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.infra.InterbankEnabled;

/**
 * EVT-02 từ gateway. Tin sai định dạng ném {@code IllegalArgumentException}/{@code
 * JacksonException} và vào {@code .DLT}; lỗi DB tạm thời được thử lại tới khi qua, lỗi khác thử số
 * lần có hạn rồi vào {@code .DLT}.
 */
@Component
@InterbankEnabled
class InterbankResultConsumer {

    static final String TOPIC = "bank.interbank.result";

    private record Result(
            UUID ref,
            String outcome,
            String partnerTxnId,
            String reasonCode,
            String correlationId) {}

    /** Mã từ đối tác đi vào audit: chỉ nhận dạng mã, không nhận chữ tự do. */
    private static final Pattern REASON_CODE = Pattern.compile("[A-Z0-9_]{1,40}");

    private static final List<String> TEMPORARY_STATE_CLASSES =
            List.of("08", "40", "53", "57", "58");

    private final SettleOutbound settle;
    private final JsonMapper json;

    InterbankResultConsumer(SettleOutbound settle, JsonMapper json) {
        this.settle = settle;
        this.json = json;
    }

    @KafkaListener(topics = TOPIC, groupId = "interbank")
    void onResult(ConsumerRecord<String, byte[]> record) {
        Result r = json.readValue(record.value(), Result.class);
        if (r == null
                || r.ref() == null
                || !("SUCCESS".equals(r.outcome()) || "REJECTED".equals(r.outcome()))
                || (r.partnerTxnId() != null && r.partnerTxnId().length() > 64)) {
            throw new IllegalArgumentException("malformed interbank result");
        }
        if (r.correlationId() != null) {
            MDC.put(CorrelationIdFilter.MDC_KEY, Masking.sanitize(r.correlationId(), 64));
        }
        try {
            settle.settle(
                    r.ref(),
                    "SUCCESS".equals(r.outcome()),
                    r.partnerTxnId(),
                    safeReason(r.reasonCode()));
        } catch (DataAccessException | TransactionException e) {
            throw recoverable(e) ? e : new PermanentFailureException(e);
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
    }

    private static String safeReason(String code) {
        return code != null && REASON_CODE.matcher(code).matches() ? code : null;
    }

    /**
     * Chỉ lỗi tạm (lock/statement timeout, deadlock, mất kết nối, lỗi mở/commit transaction) đáng
     * thử lại mãi. Lỗi khác (sai SQL, vi phạm ràng buộc) lặp lại y hệt và sẽ chặn partition.
     */
    static boolean recoverable(RuntimeException failure) {
        boolean database = false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TransientDataAccessException
                    || cause instanceof RecoverableDataAccessException
                    || cause instanceof DataAccessResourceFailureException
                    || cause instanceof SQLException sql && temporary(sql.getSQLState())) {
                return true;
            }
            database |= cause instanceof DataAccessException;
        }
        return !database && failure instanceof TransactionException;
    }

    /**
     * Spring không phân loại được mọi SQLState của PostgreSQL (vd {@code lock_timeout} 55P03 thành
     * lỗi "uncategorized"): mất kết nối (08), rollback do tranh chấp (40), thiếu tài nguyên (53),
     * server dừng/khởi động (57), lỗi hệ thống (58), không lấy được khóa, DB đang chỉ đọc.
     */
    private static boolean temporary(String state) {
        return state != null
                && (TEMPORARY_STATE_CLASSES.stream().anyMatch(state::startsWith)
                        || "55P03".equals(state)
                        || "25006".equals(state));
    }
}
