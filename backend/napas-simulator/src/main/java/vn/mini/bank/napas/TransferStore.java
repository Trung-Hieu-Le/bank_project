package vn.mini.bank.napas;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Lệnh đã nhận, giữ trong bộ nhớ: khởi động lại là mất (giới hạn của bản giả lập, BD §5). */
@Component
class TransferStore {

    enum Scenario {
        SUCCESS,
        REJECT,
        DELAY,
        NO_REPLY,
        DUPLICATE
    }

    enum Result {
        SUCCESS,
        REJECTED,
        PROCESSING
    }

    record Order(String ref, String bankCode, String accountNumber, String amount, String note) {}

    record Entry(Order order, Result result, String reasonCode, String partnerTxnId, Instant at) {}

    /** Lệnh đến đã gửi sang ngân hàng; {@code PROCESSING} = chưa nhận được trả lời. */
    record Inbound(
            String bankCode, String partnerTxnId, String amount, Result result, Instant at) {}

    /** {@code created} = false khi {@code ref} đã có từ trước. */
    record Accepted(Entry entry, boolean created) {}

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Map<String, Inbound> inbound = new ConcurrentHashMap<>();
    private volatile Scenario scenario = Scenario.SUCCESS;

    Scenario scenario() {
        return scenario;
    }

    void scenario(Scenario value) {
        this.scenario = value;
    }

    Optional<Entry> find(String ref) {
        return Optional.ofNullable(entries.get(ref));
    }

    /** Khử trùng theo {@code ref}: chỉ lần đầu được ghi. */
    Accepted accept(Order order, Result result, String reasonCode) {
        var fresh =
                new Entry(
                        order,
                        result,
                        reasonCode,
                        "NP" + UUID.randomUUID().toString().replace("-", ""),
                        Instant.now());
        Entry existing = entries.putIfAbsent(order.ref(), fresh);
        return existing == null ? new Accepted(fresh, true) : new Accepted(existing, false);
    }

    /**
     * Ghi lệnh đến theo (ngân hàng gửi, mã giao dịch). Kết quả cuối không bị ghi đè; lệnh chưa rõ
     * thì nhận kết quả của lần gửi lại, giữ thời điểm gửi đầu.
     */
    void recordInbound(Inbound attempt) {
        inbound.merge(
                attempt.bankCode() + " " + attempt.partnerTxnId(),
                attempt,
                (known, latest) ->
                        known.result() != Result.PROCESSING
                                ? known
                                : new Inbound(
                                        known.bankCode(),
                                        known.partnerTxnId(),
                                        latest.amount(),
                                        latest.result(),
                                        known.at()));
    }

    List<Inbound> inboundBetween(Instant from, Instant to) {
        return inbound.values().stream()
                .filter(e -> !e.at().isBefore(from) && e.at().isBefore(to))
                .sorted(Comparator.comparing(Inbound::at))
                .toList();
    }

    List<Entry> between(Instant from, Instant to) {
        return entries.values().stream()
                .filter(e -> !e.at().isBefore(from) && e.at().isBefore(to))
                .sorted(Comparator.comparing(Entry::at))
                .toList();
    }
}
