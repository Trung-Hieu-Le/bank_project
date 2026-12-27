package vn.mini.bank.interbank.infra;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bộ đếm của DD interbank §9. Nhãn chỉ là giá trị cố định, không bao giờ là dữ liệu của lệnh. */
@Component
@InterbankEnabled
public class InterbankMetrics {

    public static final String OUTBOUND = "OUTBOUND";
    public static final String INBOUND = "INBOUND";

    public static final String ACCESS_DENIED = "ACCESS_DENIED";
    public static final String SIGNATURE_INVALID = "SIGNATURE_INVALID";
    public static final String INBOUND_MISMATCH = "INBOUND_MISMATCH";
    public static final String RESULT_CONFLICT = "RESULT_CONFLICT";
    public static final String CLEARING_MISMATCH = "CLEARING_MISMATCH";

    private final MeterRegistry registry;

    InterbankMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** Lệnh vừa vào {@code status}. Trong transaction thì chỉ đếm sau khi commit. */
    public void transfer(String status, String direction) {
        Runnable count =
                () ->
                        registry.counter(
                                        "interbank_transfer_total",
                                        "status",
                                        status,
                                        "direction",
                                        direction)
                                .increment();
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            count.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        count.run();
                    }
                });
    }

    /** Sự kiện bảo mật: đếm ngay, kể cả khi transaction sau đó rollback. */
    public void security(String type) {
        registry.counter("interbank_security_total", "type", type).increment();
    }
}
