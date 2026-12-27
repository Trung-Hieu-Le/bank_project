package vn.mini.bank.interbank.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.PartnerStatement;
import vn.mini.bank.interbank.domain.ReconciliationItem;
import vn.mini.bank.interbank.domain.ReconciliationItem.Type;
import vn.mini.bank.interbank.domain.ReconciliationRepository;
import vn.mini.bank.interbank.domain.ReconciliationRepository.Clearing;
import vn.mini.bank.interbank.domain.ReconciliationRepository.Order;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankMetrics;

/**
 * Đối soát (FR-10, DD §9). Chỉ BÁO lệch vào {@code interbank_reconciliation_item}; không đổi tiền
 * hay trạng thái lệnh.
 *
 * <p>So sao kê: lệnh tạo từ đầu ngày hôm qua (giờ Việt Nam), hoặc sớm hơn nếu các ngày trước chưa
 * so được vì thiếu sao kê; lấy sao kê sớm hơn một ngày để không lệch ở ranh giới ngày. Lệnh và ngày
 * của điểm lệch còn mở cũng được so lại để đóng được. Bỏ qua lệnh và dòng sao kê mới hơn 5 phút. Số
 * dư bù trừ tính trên mọi lệnh. Mọi số liệu phía ngân hàng đọc trong một transaction {@code
 * REPEATABLE READ}. Gọi gateway ngoài transaction.
 *
 * <p>Chạy nhiều instance an toàn: mỗi (loại, khóa) chỉ có một dòng còn mở. Lần chạy sau thấy khóa
 * đã khớp thì đóng dòng đó.
 */
@Component
@InterbankEnabled
public class ReconciliationRun {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationRun.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Duration SETTLING = Duration.ofMinutes(5);

    /** Trần số ngày so bù và số ngày so lại, để một lần chạy không gọi đối tác vô hạn. */
    private static final int MAX_DAYS = 60;

    private static final String CLEARING_KEY = "CLEARING";
    private static final int MAX_DETAIL = 200;
    private static final Pattern UUID_FORMAT =
            Pattern.compile(
                    "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /**
     * @param statementCompared {@code false} khi không lấy được sao kê: chỉ kiểm số dư bù trừ
     * @param found mọi điểm lệch thấy ở lần chạy này, kể cả điểm đã ghi từ trước
     */
    public record Result(boolean statementCompared, List<ReconciliationItem> found) {}

    private record Comparison(
            Map<String, ReconciliationItem> found,
            Set<String> matched,
            Map<String, LocalDate> statementDays) {}

    /** Ngày lấy sao kê và lệnh của điểm lệch còn mở. */
    private record Scope(LocalDate from, SortedSet<LocalDate> days, Set<UUID> openOrders) {}

    private final ReconciliationRepository repository;
    private final PartnerStatement statement;
    private final AuditWriter audit;
    private final InterbankMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate readTx;
    private final TransactionTemplate writeTx;

    ReconciliationRun(
            ReconciliationRepository repository,
            PartnerStatement statement,
            AuditWriter audit,
            InterbankMetrics metrics,
            Clock clock,
            PlatformTransactionManager tm) {
        this.repository = repository;
        this.statement = statement;
        this.audit = audit;
        this.metrics = metrics;
        this.clock = clock;
        this.readTx = new TransactionTemplate(tm);
        this.readTx.setReadOnly(true);
        this.readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.writeTx = new TransactionTemplate(tm);
    }

    @Scheduled(
            initialDelayString = "${interbank.reconciliation-interval-minutes:60}",
            fixedDelayString = "${interbank.reconciliation-interval-minutes:60}",
            timeUnit = TimeUnit.MINUTES)
    public void scheduled() {
        try {
            run();
        } catch (RuntimeException e) {
            log.warn("interbank reconciliation failed", e);
        }
    }

    public Result run() {
        return runAt(clock.instant());
    }

    /** {@code now} quyết định cửa sổ ngày và mốc 5 phút. */
    public Result runAt(Instant now) {
        Scope scope = scope(now);
        Optional<List<PartnerStatement.Item>> partner = fetch(scope.days());
        Comparison comparison = readTx.execute(status -> compare(partner, scope, now));
        write(comparison, scope, partner.isPresent(), now);
        return new Result(partner.isPresent(), List.copyOf(comparison.found().values()));
    }

    private Scope scope(Instant now) {
        LocalDate today = day(now);
        LocalDate from = today.minusDays(1);
        LocalDate pending = repository.compareFrom().orElse(from);
        if (pending.isBefore(today.minusDays(MAX_DAYS))) {
            log.error(
                    "interbank reconciliation gap too old, days before the last {} skipped",
                    MAX_DAYS);
            pending = today.minusDays(MAX_DAYS);
        }
        if (pending.isBefore(from)) {
            from = pending;
        }
        var days = new TreeSet<LocalDate>();
        for (LocalDate d = from.minusDays(1); !d.isAfter(today); d = d.plusDays(1)) {
            days.add(d);
        }

        var openDays = new TreeMap<LocalDate, List<UUID>>(Comparator.reverseOrder());
        for (var ref : repository.openRefs()) {
            LocalDate d =
                    ref.orderCreatedAt() != null
                            ? day(ref.orderCreatedAt())
                            : ref.statementDay() != null
                                    ? ref.statementDay()
                                    : day(ref.foundAt()).minusDays(1);
            var orders = openDays.computeIfAbsent(d, k -> new ArrayList<>());
            if (ref.transferId() != null) {
                orders.add(ref.transferId());
            }
        }
        if (openDays.size() > MAX_DAYS) {
            log.warn(
                    "interbank reconciliation has open items on too many days, oldest not rechecked");
        }
        var openOrders = new HashSet<UUID>();
        openDays.entrySet().stream()
                .limit(MAX_DAYS)
                .forEach(e -> {
                    for (int shift = -1; shift <= 1; shift++) {
                        LocalDate d = e.getKey().plusDays(shift);
                        if (!d.isAfter(today)) {
                            days.add(d);
                        }
                    }
                    openOrders.addAll(e.getValue());
                });
        return new Scope(from, days, openOrders);
    }

    private static LocalDate day(Instant at) {
        return LocalDate.ofInstant(at, ZONE);
    }

    /** Thiếu một ngày thì bỏ cả phần so sao kê. */
    private Optional<List<PartnerStatement.Item>> fetch(SortedSet<LocalDate> days) {
        var items = new ArrayList<PartnerStatement.Item>();
        try {
            for (LocalDate day : days) {
                items.addAll(statement.forDate(day));
            }
        } catch (InterbankException e) {
            log.warn("interbank statement unavailable, only clearing balance is checked");
            return Optional.empty();
        }
        return Optional.of(items);
    }

    private Comparison compare(
            Optional<List<PartnerStatement.Item>> partner, Scope scope, Instant now) {
        var result = new Comparison(new LinkedHashMap<>(), new HashSet<>(), new HashMap<>());
        compareClearing(result, now);
        partner.ifPresent(items -> compareStatement(result, items, scope, now));
        return result;
    }

    private void compareClearing(Comparison result, Instant now) {
        Clearing clearing = repository.clearing(OutboundLedger.CLEARING_ID);
        if (clearing.balance().compareTo(clearing.expected()) == 0) {
            result.matched().add(CLEARING_KEY);
            return;
        }
        add(
                result,
                Type.CLEARING_BALANCE,
                CLEARING_KEY,
                null,
                "balance=%s expected=%s"
                        .formatted(plain(clearing.balance()), plain(clearing.expected())),
                now);
    }

    private void compareStatement(
            Comparison result, List<PartnerStatement.Item> items, Scope scope, Instant now) {
        Instant cutoff = now.minus(SETTLING);
        Instant windowStart = scope.from().atStartOfDay(ZONE).toInstant();

        var partner = new LinkedHashMap<String, PartnerStatement.Item>();
        var outboundIds = new HashSet<UUID>();
        var inboundTxns = new HashSet<String>();
        for (var item : items) {
            String key = key(item);
            if (key == null) {
                log.warn("interbank statement line ignored: missing reference");
                continue;
            }
            partner.put(key, item);
            if (item.at() != null) {
                result.statementDays().put(key, day(item.at()));
            }
            if ("INBOUND".equals(item.direction())) {
                inboundTxns.add(item.partnerTxnId());
            } else if (UUID_FORMAT.matcher(item.ref()).matches()) {
                outboundIds.add(UUID.fromString(item.ref()));
            }
        }

        // Cửa sổ ngày, cộng lệnh cũ hơn đang có điểm lệch mở.
        var window = new ArrayList<>(repository.ordersCreatedFrom(windowStart));
        var older = new HashSet<>(scope.openOrders());
        window.forEach(o -> older.remove(o.id()));
        window.addAll(repository.ordersByIds(older));
        var bank = new HashMap<String, Order>();
        window.forEach(o -> bank.put(key(o), o));
        repository.outboundByIds(outboundIds).forEach(o -> bank.put(key(o), o));
        repository.inboundByPartnerTxnIds(inboundTxns).forEach(o -> bank.put(key(o), o));

        partner.forEach((key, item) -> {
            if (item.at() != null && item.at().isAfter(cutoff)) {
                return;
            }
            Order order = bank.get(key);
            if (order == null) {
                // Lệnh đến mà đối tác chưa thấy thành công thì không có tiền nào bị thiếu.
                if (!"INBOUND".equals(item.direction()) || "SUCCESS".equals(item.result())) {
                    add(result, Type.MISSING_AT_BANK, key, null, describe(key, item), now);
                }
            } else if (!order.createdAt().isAfter(cutoff)) {
                compareOrder(result, key, order, item, now);
            }
        });

        for (Order order : window) {
            String key = key(order);
            if (partner.containsKey(key) || order.createdAt().isAfter(cutoff)) {
                continue;
            }
            if (mustBeAtPartner(order)) {
                add(
                        result,
                        Type.MISSING_AT_PARTNER,
                        key,
                        order.id(),
                        "%s %s status=%s amount=%s"
                                .formatted(
                                        order.direction(),
                                        order.bankCode(),
                                        order.status(),
                                        plain(order.amount())),
                        now);
            } else {
                result.matched().add(key);
            }
        }
    }

    private void compareOrder(
            Comparison result, String key, Order order, PartnerStatement.Item item, Instant now) {
        BigDecimal amount = amount(item.amount());
        if (amount == null || amount.compareTo(order.amount()) != 0) {
            add(
                    result,
                    Type.AMOUNT_MISMATCH,
                    key,
                    order.id(),
                    "bank=%s partner=%s".formatted(plain(order.amount()), safe(item.amount())),
                    now);
        } else if (!statusAgrees(order, item.result())) {
            add(
                    result,
                    Type.STATUS_MISMATCH,
                    key,
                    order.id(),
                    "%s bank=%s partner=%s"
                            .formatted(order.direction(), order.status(), safe(item.result())),
                    now);
        } else {
            result.matched().add(key);
        }
    }

    /**
     * Lệnh đã đi tiền phải có ở đối tác. Lệnh còn {@code PENDING} chỉ tính khi đã hết truy vấn lại:
     * trước đó job truy vấn còn gửi lại.
     */
    private static boolean mustBeAtPartner(Order order) {
        return "COMPLETED".equals(order.status())
                || ("PENDING".equals(order.status()) && order.manualReview());
    }

    private static boolean statusAgrees(Order order, String partner) {
        boolean inbound = "INBOUND".equals(order.direction());
        return switch (order.status()) {
            case "COMPLETED" -> "SUCCESS".equals(partner);
            case "FAILED" ->
                    "REJECTED".equals(partner) || (inbound && "PROCESSING".equals(partner));
            case "PENDING" -> "PROCESSING".equals(partner);
            default -> false; // PENDING_OTP: chưa bao giờ được gửi đi
        };
    }

    private void write(Comparison comparison, Scope scope, boolean compared, Instant now) {
        writeTx.executeWithoutResult(status -> {
            if (compared) {
                repository.advanceCompareFrom(day(now).minusDays(1));
            } else {
                repository.holdCompareFrom(scope.from());
            }
            for (String key : repository.openKeys()) {
                var current = comparison.found().get(key);
                if (current != null) {
                    repository.resolve(key, current.type(), now);
                } else if (comparison.matched().contains(key)) {
                    repository.resolve(key, null, now);
                }
            }
            for (var item : comparison.found().values()) {
                if (!repository.insertIfNew(item, comparison.statementDays().get(item.key()))) {
                    continue;
                }
                log.error(
                        "interbank reconciliation mismatch type={} ref={}",
                        item.type(),
                        item.transferRef());
                if (item.type() == Type.CLEARING_BALANCE) {
                    log.error("security_event=INTERBANK_CLEARING_MISMATCH {}", item.detail());
                    metrics.security(InterbankMetrics.CLEARING_MISMATCH);
                    audit.record(
                            AuditWriter.Event.interbank(
                                    "INTERBANK_CLEARING_MISMATCH",
                                    "FAILURE",
                                    null,
                                    null,
                                    null,
                                    item.detail()));
                }
            }
        });
    }

    private static void add(
            Comparison result, Type type, String key, UUID ref, String detail, Instant now) {
        String cut = detail.length() > MAX_DETAIL ? detail.substring(0, MAX_DETAIL) : detail;
        result.found().put(key, new ReconciliationItem(type, key, ref, cut, now));
    }

    private static String key(Order order) {
        return "INBOUND".equals(order.direction())
                ? "IN:" + order.bankCode() + ":" + order.partnerTxnId()
                : "OUT:" + order.id();
    }

    /** {@code null} nếu dòng sao kê không có mã để nhận ra. */
    private static String key(PartnerStatement.Item item) {
        if ("INBOUND".equals(item.direction())) {
            return item.bankCode() == null || item.partnerTxnId() == null
                    ? null
                    : "IN:" + safe(item.bankCode(), 10) + ":" + safe(item.partnerTxnId(), 64);
        }
        if (item.ref() == null) {
            return null;
        }
        String ref = safe(item.ref(), 64);
        return "OUT:" + (UUID_FORMAT.matcher(ref).matches() ? ref.toLowerCase() : ref);
    }

    private static String describe(String key, PartnerStatement.Item item) {
        return "%s result=%s amount=%s".formatted(key, safe(item.result()), safe(item.amount()));
    }

    private static BigDecimal amount(String value) {
        if (value == null || !value.matches("[0-9]{1,18}")) {
            return null;
        }
        return new BigDecimal(value);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static String safe(String value) {
        return safe(value, 20);
    }

    private static String safe(String value, int max) {
        return value == null ? "?" : Masking.sanitize(value, max);
    }
}
