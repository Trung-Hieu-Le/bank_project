package vn.mini.bank.interbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.interbank.application.CreateOutboundCommand;
import vn.mini.bank.interbank.application.OutboundTransferService;
import vn.mini.bank.interbank.application.ReceiveInbound;
import vn.mini.bank.interbank.application.ReconciliationRun;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.PartnerStatement;
import vn.mini.bank.interbank.domain.ReconciliationItem;
import vn.mini.bank.interbank.domain.ReconciliationItem.Type;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/**
 * T12 (FR-10): đối soát trên database riêng, để "không lệch" nghĩa là đúng không có gì. Sao kê giả
 * được dựng từ chính dữ liệu ngân hàng rồi cố ý làm sai từng chỗ. Dữ liệu giả.
 */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "interbank.enabled=true",
            "interbank.internal-hmac-key=test-only-key-0123456789-abcdefghij",
            "interbank.reconciliation-interval-minutes=600",
            "management.endpoints.web.exposure.include=health,metrics",
            "transfer.events.kafka-enabled=true",
            "spring.kafka.bootstrap-servers=127.0.0.1:1",
            "spring.kafka.admin.auto-create=false",
            "spring.kafka.listener.auto-startup=false",
            "spring.kafka.producer.properties.max.block.ms=200"
        })
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(ReconciliationTest.JobsConfig.class)
class ReconciliationTest extends AbstractContainerTest {

    private static final String DATABASE = "recon";
    private static final String CLEARING = "00000000-0000-4000-8000-000000000002";

    static {
        try {
            var created =
                    POSTGRES.execInContainer("createdb", "-U", POSTGRES.getUsername(), DATABASE);
            if (created.getExitCode() != 0) {
                throw new IllegalStateException("cannot create database: " + created.getStderr());
            }
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void isolatedDatabase(DynamicPropertyRegistry registry) {
        // Lớp cha đã đặt spring.datasource.url; thuộc tính của pool ghi đè nó.
        registry.add(
                "spring.datasource.hikari.jdbc-url",
                () -> POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/recon"));
    }

    @Autowired ReconciliationRun reconciliation;
    @Autowired OutboundTransferService outbound;
    @Autowired ReceiveInbound inbound;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired MeterRegistry metrics;
    @MockitoBean BeneficiaryDirectory directory;
    @MockitoBean PartnerStatement statement;

    private TransferFixtures fx;
    private UUID user;
    private Acct account;
    private final List<PartnerStatement.Item> partner = new ArrayList<>();

    @BeforeEach
    void setUp() {
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo(DATABASE);
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        account = fx.account(user, 5_000_000);
        when(directory.accountName(any(), any())).thenReturn("NGUOI NHAN THU");
        partner.clear();
        doAnswer(
                        call -> {
                            LocalDate day = call.getArgument(0);
                            return partner.stream()
                                    .filter(i -> LocalDate.ofInstant(i.at(), zone()).equals(day))
                                    .toList();
                        })
                .when(statement)
                .forDate(any());
        partner.addAll(mirror());
    }

    private static ZoneId zone() {
        return ZoneId.of("Asia/Ho_Chi_Minh");
    }

    /** Sau mốc 5 phút đối với mọi lệnh vừa tạo. */
    private static Instant later() {
        return Instant.now().plus(10, ChronoUnit.MINUTES);
    }

    /** Sao kê khớp hoàn toàn với database hiện tại. */
    private List<PartnerStatement.Item> mirror() {
        return jdbc.sql(
                        "SELECT id, direction, status, bank_code, amount, partner_txn_id,"
                                + " created_at FROM interbank_transfer WHERE status <>"
                                + " 'PENDING_OTP'")
                .query((rs, row) -> {
                    boolean in = "INBOUND".equals(rs.getString("direction"));
                    String result =
                            switch (rs.getString("status")) {
                                case "COMPLETED" -> "SUCCESS";
                                case "FAILED" -> "REJECTED";
                                default -> "PROCESSING";
                            };
                    return new PartnerStatement.Item(
                            in ? null : rs.getString("id"),
                            rs.getString("direction"),
                            rs.getString("bank_code"),
                            rs.getBigDecimal("amount").toBigInteger().toString(),
                            result,
                            rs.getString("partner_txn_id"),
                            rs.getTimestamp("created_at").toInstant());
                })
                .list();
    }

    private UUID order(long amount) {
        UUID ref =
                outbound.create(
                                new CreateOutboundCommand(
                                        user,
                                        "key-" + UUID.randomUUID(),
                                        account.id(),
                                        "DEMOB",
                                        "1234567890",
                                        Money.vnd(amount),
                                        "thu",
                                        "127.0.0.1"))
                        .transfer()
                        .id();
        partner.add(item(ref.toString(), amount, "PROCESSING", Instant.now()));
        return ref;
    }

    private static PartnerStatement.Item item(String ref, long amount, String result, Instant at) {
        return new PartnerStatement.Item(
                ref, "OUTBOUND", "DEMOB", Long.toString(amount), result, "P", at);
    }

    private void complete(UUID ref) {
        jdbc.sql(
                        "UPDATE interbank_transfer SET status = 'COMPLETED', completed_at = now(),"
                                + " partner_txn_id = 'P' WHERE id = ?")
                .param(ref)
                .update();
    }

    private void partnerSays(UUID ref, long amount, String result) {
        partner.removeIf(i -> ref.toString().equals(i.ref()));
        partner.add(item(ref.toString(), amount, result, Instant.now()));
    }

    private String receive(long amount) {
        String txn = "T" + UUID.randomUUID().toString().replace("-", "");
        inbound.receive(
                new ReceiveInbound.Request(
                        "DEMOB", txn, account.number(), Money.vnd(amount), null, null));
        return txn;
    }

    private static PartnerStatement.Item inboundItem(String txn, long amount, String result) {
        return new PartnerStatement.Item(
                null, "INBOUND", "DEMOB", Long.toString(amount), result, txn, Instant.now());
    }

    private List<ReconciliationItem> found(UUID ref) {
        return reconciliation.runAt(later()).found().stream()
                .filter(i -> i.key().equals("OUT:" + ref))
                .toList();
    }

    private long open(String key, Type type) {
        return fx.count(
                "SELECT count(*) FROM interbank_reconciliation_item WHERE item_key = ? AND type ="
                        + " ? AND resolved_at IS NULL",
                key,
                type.name());
    }

    private String money() {
        return jdbc.sql(
                        "SELECT (SELECT string_agg(id || ':' || balance, ',' ORDER BY id) FROM"
                                + " account) || (SELECT string_agg(id || ':' || status, ',' ORDER"
                                + " BY id) FROM interbank_transfer) || (SELECT count(*) FROM"
                                + " ledger_entry)")
                .query(String.class)
                .single();
    }

    @Test
    void cleanRunReportsNothing() {
        UUID completed = order(150_000);
        complete(completed);
        partnerSays(completed, 150_000, "SUCCESS");
        order(100_000);
        String accepted = receive(70_000);
        partner.add(inboundItem(accepted, 70_000, "SUCCESS"));
        String rejected = "T" + UUID.randomUUID().toString().replace("-", "");
        inbound.receive(
                new ReceiveInbound.Request(
                        "DEMOB", rejected, "999999999999", Money.vnd(1000), null, null));
        partner.add(inboundItem(rejected, 1000, "REJECTED"));
        partner.clear();
        partner.addAll(mirror());

        // Đóng điểm lệch do các test khác để lại, rồi chạy lại phải sạch.
        reconciliation.runAt(later());
        var result = reconciliation.runAt(later());

        assertThat(result.statementCompared()).isTrue();
        assertThat(result.found()).isEmpty();
    }

    @Test
    void wrongAmountAndWrongStatusAreDetectedOnceWithoutTouchingMoneyThenResolved() {
        UUID amount = order(150_000);
        complete(amount);
        partnerSays(amount, 149_000, "SUCCESS");
        UUID status = order(120_000);
        complete(status);
        partnerSays(status, 120_000, "REJECTED");
        String before = money();

        assertThat(found(amount))
                .singleElement()
                .satisfies(i -> {
                    assertThat(i.type()).isEqualTo(Type.AMOUNT_MISMATCH);
                    assertThat(i.transferRef()).isEqualTo(amount);
                    assertThat(i.detail()).isEqualTo("bank=150000 partner=149000");
                });
        assertThat(found(status))
                .extracting(ReconciliationItem::type)
                .containsExactly(Type.STATUS_MISMATCH);
        assertThat(open("OUT:" + amount, Type.AMOUNT_MISMATCH)).isEqualTo(1);
        assertThat(open("OUT:" + status, Type.STATUS_MISMATCH)).isEqualTo(1);
        assertThat(money()).isEqualTo(before);

        partnerSays(amount, 150_000, "SUCCESS");
        assertThat(found(amount)).isEmpty();
        assertThat(open("OUT:" + amount, Type.AMOUNT_MISMATCH)).isZero();
        assertThat(open("OUT:" + status, Type.STATUS_MISMATCH)).isEqualTo(1);
    }

    @Test
    void missingOnEitherSideIsDetected() {
        UUID atBankOnly = order(130_000);
        complete(atBankOnly);
        partner.removeIf(i -> atBankOnly.toString().equals(i.ref()));
        UUID atPartnerOnly = UUID.randomUUID();
        partner.add(item(atPartnerOnly.toString(), 5000, "SUCCESS", Instant.now()));
        String unknownInbound = "UNKNOWN" + UUID.randomUUID().toString().substring(0, 8);
        partner.add(inboundItem(unknownInbound, 6000, "SUCCESS"));
        // Đối tác gửi mà không chắc kết quả: chưa có tiền nào lệch.
        partner.add(inboundItem("LOST-" + unknownInbound, 6000, "PROCESSING"));
        // Lệnh còn đang truy vấn lại thì chưa tính; hết lượt thì tính.
        UUID waiting = order(1000);
        partner.removeIf(i -> waiting.toString().equals(i.ref()));

        var result = reconciliation.runAt(later()).found();

        assertThat(result)
                .filteredOn(i -> i.type() == Type.MISSING_AT_PARTNER)
                .extracting(ReconciliationItem::transferRef)
                .contains(atBankOnly)
                .doesNotContain(waiting);
        assertThat(result)
                .filteredOn(i -> i.type() == Type.MISSING_AT_BANK)
                .extracting(ReconciliationItem::key)
                .contains("OUT:" + atPartnerOnly, "IN:DEMOB:" + unknownInbound)
                .doesNotContain("IN:DEMOB:LOST-" + unknownInbound);

        jdbc.sql("UPDATE interbank_transfer SET manual_review = true WHERE id = ?")
                .param(waiting)
                .update();
        assertThat(found(waiting))
                .extracting(ReconciliationItem::type)
                .containsExactly(Type.MISSING_AT_PARTNER);
    }

    /** R17: lệnh đã ra khỏi cửa sổ so sánh thì điểm lệch còn mở vẫn được so lại và đóng. */
    @Test
    void openItemIsComparedAgainAfterItsOrderLeftTheWindow() {
        UUID ref = order(160_000);
        complete(ref);
        partnerSays(ref, 159_000, "SUCCESS");
        assertThat(found(ref)).hasSize(1);

        partnerSays(ref, 160_000, "SUCCESS");
        reconciliation.runAt(Instant.now().plus(5, ChronoUnit.DAYS));

        assertThat(open("OUT:" + ref, Type.AMOUNT_MISMATCH)).isZero();
    }

    /** R17: ngày không lấy được sao kê không bị bỏ qua. */
    @Test
    void daysWithoutStatementAreComparedByALaterRun() {
        UUID ref = order(170_000);
        complete(ref);
        partnerSays(ref, 169_000, "SUCCESS");
        var real = List.copyOf(partner);
        doAnswer(
                        call -> {
                            throw new InterbankException(InterbankErrorCode.PARTNER_UNAVAILABLE);
                        })
                .when(statement)
                .forDate(any());
        assertThat(reconciliation.runAt(later()).statementCompared()).isFalse();

        doAnswer(call ->
                        real.stream()
                                .filter(i ->
                                        LocalDate.ofInstant(i.at(), zone())
                                                .equals(call.getArgument(0)))
                                .toList())
                .when(statement)
                .forDate(any());
        reconciliation.runAt(Instant.now().plus(5, ChronoUnit.DAYS));

        assertThat(open("OUT:" + ref, Type.AMOUNT_MISMATCH)).isEqualTo(1);
    }

    /** R18: một job đứng lâu (đối soát chờ đối tác) không làm các job định kỳ khác dừng. */
    @Test
    void aStuckScheduledJobDoesNotStallTheOthers(@Autowired Jobs jobs) throws Exception {
        jobs.armed.set(true);
        try {
            assertThat(jobs.stuck.await(5, TimeUnit.SECONDS)).isTrue();
            int before = jobs.ticks.get();
            Thread.sleep(1500);
            assertThat(jobs.ticks.get()).isGreaterThan(before + 1);
        } finally {
            jobs.armed.set(false);
            jobs.release.countDown();
        }
    }

    static class Jobs {
        final AtomicBoolean armed = new AtomicBoolean();
        final CountDownLatch stuck = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger ticks = new AtomicInteger();

        @Scheduled(fixedDelay = 50)
        void slow() throws InterruptedException {
            if (armed.get()) {
                stuck.countDown();
                release.await(10, TimeUnit.SECONDS);
            }
        }

        @Scheduled(fixedDelay = 200)
        void tick() {
            ticks.incrementAndGet();
        }
    }

    @TestConfiguration
    static class JobsConfig {
        @Bean
        Jobs jobs() {
            return new Jobs();
        }
    }

    @Test
    void ordersNewerThanFiveMinutesAreNotCompared() {
        UUID ref = order(140_000);
        complete(ref);
        partnerSays(ref, 1, "REJECTED");

        assertThat(reconciliation.run().found()).noneMatch(i -> i.key().equals("OUT:" + ref));
        partner.removeIf(i -> ref.toString().equals(i.ref()));
        assertThat(reconciliation.run().found()).noneMatch(i -> i.key().equals("OUT:" + ref));
        assertThat(found(ref)).hasSize(1);
    }

    @Test
    void clearingBalanceMismatchIsDetectedAuditedAndCountedEvenWithoutStatement() {
        when(statement.forDate(any())).thenReturn(List.of());
        doAnswer(
                        call -> {
                            throw new InterbankException(InterbankErrorCode.PARTNER_UNAVAILABLE);
                        })
                .when(statement)
                .forDate(any());
        double counted = securityCount();
        long audited = audits("INTERBANK_CLEARING_MISMATCH");
        adjustClearing(1);
        try {
            var result = reconciliation.runAt(later());
            reconciliation.runAt(later());

            assertThat(result.statementCompared()).isFalse();
            assertThat(result.found())
                    .extracting(ReconciliationItem::type)
                    .containsExactly(Type.CLEARING_BALANCE);
            assertThat(open("CLEARING", Type.CLEARING_BALANCE)).isEqualTo(1);
            assertThat(audits("INTERBANK_CLEARING_MISMATCH")).isEqualTo(audited + 1);
            assertThat(securityCount()).isEqualTo(counted + 1);
        } finally {
            adjustClearing(-1);
        }
        assertThat(reconciliation.runAt(later()).found()).isEmpty();
        assertThat(open("CLEARING", Type.CLEARING_BALANCE)).isZero();
    }

    private void adjustClearing(int by) {
        jdbc.sql("UPDATE account SET balance = balance + ? WHERE id = ?::uuid")
                .param(BigDecimal.valueOf(by))
                .param(CLEARING)
                .update();
    }

    private double securityCount() {
        return metrics.counter("interbank_security_total", "type", "CLEARING_MISMATCH").count();
    }

    private long audits(String type) {
        return fx.count("SELECT count(*) FROM audit_log WHERE event_type = ?", type);
    }

    private org.springframework.mock.web.MockHttpServletResponse get(String path, String role)
            throws Exception {
        var request = MockMvcRequestBuilders.get(path);
        if (role != null) {
            request.header("Authorization", TestTokens.bearer(user, role));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    @Test
    void adminListsOpenItemsWithPagingAndAudit() throws Exception {
        partner.add(item(UUID.randomUUID().toString(), 1, "SUCCESS", Instant.now()));
        partner.add(item(UUID.randomUUID().toString(), 2, "SUCCESS", Instant.now()));
        reconciliation.runAt(later());
        String path = "/admin/interbank/reconciliation";

        assertThat(get(path, null).getStatus()).isEqualTo(401);
        assertThat(get(path, "CUSTOMER").getStatus()).isEqualTo(403);
        for (String bad : new String[] {"?size=0", "?size=101", "?page=-1", "?page=x"}) {
            assertThat(get(path + bad, "ADMIN").getStatus()).as(bad).isEqualTo(400);
        }
        long audited = audits("INTERBANK_ADMIN_VIEW");

        var first = get(path + "?page=0&size=1", "ADMIN");
        var second = get(path + "?page=1&size=1", "ADMIN");

        assertThat(first.getStatus()).isEqualTo(200);
        assertThat(first.getHeader("Cache-Control")).isEqualTo("no-store");
        var body = json.readTree(first.getContentAsString());
        assertThat(body.get("items").size()).isEqualTo(1);
        assertThat(body.get("hasNext").asBoolean()).isTrue();
        assertThat(body.get("items").get(0).get("type").asString()).isNotBlank();
        assertThat(body.get("items").get(0).get("foundAt").asString()).isNotBlank();
        assertThat(second.getContentAsString()).isNotEqualTo(first.getContentAsString());
        assertThat(audits("INTERBANK_ADMIN_VIEW")).isEqualTo(audited + 2);
    }

    @Test
    void metricsFollowCommittedStateAndAreAdminOnly() throws Exception {
        double created = transfers("PENDING", "OUTBOUND");
        double received = transfers("COMPLETED", "INBOUND");
        UUID ref = order(1000);
        receive(2000);

        assertThat(transfers("PENDING", "OUTBOUND")).isEqualTo(created + 1);
        assertThat(transfers("COMPLETED", "INBOUND")).isEqualTo(received + 1);
        assertThat(gauge("interbank_pending_oldest_seconds")).isPositive();

        double manual = gauge("interbank_manual_review");
        jdbc.sql("UPDATE interbank_transfer SET manual_review = true WHERE id = ?")
                .param(ref)
                .update();
        assertThat(gauge("interbank_manual_review")).isEqualTo(manual + 1);
        // Chốt muộn vẫn giữ cờ, nhưng không còn chờ người xử lý.
        complete(ref);
        assertThat(gauge("interbank_manual_review")).isEqualTo(manual);
        assertThat(gauge("interbank_reconciliation_items"))
                .isEqualTo(
                        fx.count(
                                "SELECT count(*) FROM interbank_reconciliation_item WHERE"
                                        + " resolved_at IS NULL"));

        String path = "/actuator/metrics/interbank_transfer_total";
        assertThat(get(path, null).getStatus()).isEqualTo(401);
        assertThat(get(path, "CUSTOMER").getStatus()).isEqualTo(403);
        assertThat(get(path, "ADMIN").getStatus()).isEqualTo(200);
    }

    private double transfers(String status, String direction) {
        return metrics.counter("interbank_transfer_total", "status", status, "direction", direction)
                .count();
    }

    private double gauge(String name) {
        return metrics.get(name).gauge().value();
    }
}
