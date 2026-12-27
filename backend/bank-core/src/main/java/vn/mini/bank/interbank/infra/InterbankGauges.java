package vn.mini.bank.interbank.infra;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Gauge đọc thẳng DB mỗi lần được hỏi (mọi instance thấy cùng giá trị). DB lỗi thì Micrometer trả
 * NaN. Lệnh được chốt muộn vẫn giữ {@code manual_review = true}, nên chỉ đếm lệnh còn {@code
 * PENDING}.
 */
@Component
@InterbankEnabled
class InterbankGauges {

    InterbankGauges(MeterRegistry registry, JdbcClient jdbc) {
        gauge(
                registry,
                jdbc,
                "interbank_pending_oldest_seconds",
                "SELECT COALESCE(EXTRACT(EPOCH FROM now() - min(created_at)), 0) FROM"
                        + " interbank_transfer WHERE status = 'PENDING'");
        gauge(
                registry,
                jdbc,
                "interbank_manual_review",
                "SELECT count(*) FROM interbank_transfer WHERE status = 'PENDING' AND"
                        + " manual_review");
        gauge(
                registry,
                jdbc,
                "interbank_reconciliation_items",
                "SELECT count(*) FROM interbank_reconciliation_item WHERE resolved_at IS NULL");
    }

    private static void gauge(MeterRegistry registry, JdbcClient jdbc, String name, String sql) {
        Gauge.builder(name, () -> jdbc.sql(sql).query(Double.class).single()).register(registry);
    }
}
