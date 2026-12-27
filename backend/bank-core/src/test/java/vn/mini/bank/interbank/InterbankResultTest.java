package vn.mini.bank.interbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.account.AccountBalances;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.application.CreateOutboundCommand;
import vn.mini.bank.interbank.application.OutboundTransferService;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** T8 (FR-06, FR-07, NFR-01): kết quả đi qua Kafka thật. Dữ liệu giả. */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "interbank.enabled=true",
            "interbank.internal-hmac-key=test-only-key-0123456789-abcdefghij",
            "transfer.events.kafka-enabled=true"
        })
@ActiveProfiles("test")
class InterbankResultTest extends AbstractContainerTest {

    private static final String TOPIC = "bank.interbank.result";
    private static final String CLEARING = "00000000-0000-4000-8000-000000000002";

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.2.2");

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired OutboundTransferService service;
    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired DataSource dataSource;
    @MockitoBean BeneficiaryDirectory directory;
    @MockitoSpyBean AccountBalances balances;

    private TransferFixtures fx;
    private UUID user;
    private Acct source;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        user = fx.user();
        source = fx.account(user, 1_000_000);
        when(directory.accountName(any(), any())).thenReturn("NGUOI NHAN THU");
    }

    private UUID order(long amount) {
        return service.create(
                        new CreateOutboundCommand(
                                user,
                                "key-" + UUID.randomUUID(),
                                source.id(),
                                "DEMOB",
                                "1234567890",
                                Money.vnd(amount),
                                "thu",
                                "127.0.0.1"))
                .transfer()
                .id();
    }

    private void publish(String key, String payload) {
        kafka.send(TOPIC, key, payload.getBytes(StandardCharsets.UTF_8)).join();
    }

    /** Đúng hình dạng gateway gửi: đủ năm trường, {@code reasonCode} null khi không từ chối. */
    private void result(UUID ref, String outcome) {
        result(ref, outcome, "REJECTED".equals(outcome) ? "\"ACCOUNT_REJECTED\"" : "null");
    }

    private void result(UUID ref, String outcome, String reasonJson) {
        publish(
                ref.toString(),
                ("{\"ref\":\"%s\",\"outcome\":\"%s\",\"partnerTxnId\":\"P-%s\","
                                + "\"reasonCode\":%s,\"correlationId\":\"c1\"}")
                        .formatted(ref, outcome, ref.toString().substring(0, 8), reasonJson));
    }

    private String refundDetail(UUID ref) {
        return jdbc.sql(
                        "SELECT detail FROM audit_log WHERE interbank_transfer_id = :r AND"
                                + " event_type = 'INTERBANK_REFUNDED'")
                .param("r", ref)
                .query(String.class)
                .single();
    }

    private long entries(UUID ref) {
        return fx.count("SELECT count(*) FROM ledger_entry WHERE interbank_transfer_id = ?", ref);
    }

    private long audits(UUID ref, String type) {
        return jdbc.sql(
                        "SELECT count(*) FROM audit_log WHERE interbank_transfer_id = :r AND"
                                + " event_type = :t")
                .param("r", ref)
                .param("t", type)
                .query(Long.class)
                .single();
    }

    private String status(UUID ref) {
        return jdbc.sql("SELECT status FROM interbank_transfer WHERE id = ?")
                .param(ref)
                .query(String.class)
                .single();
    }

    private BigDecimal balance(Object accountId) {
        return jdbc.sql("SELECT balance FROM account WHERE id = ?::uuid")
                .param(accountId.toString())
                .query(BigDecimal.class)
                .single();
    }

    private BigDecimal usedToday() {
        return jdbc.sql("SELECT coalesce(sum(amount), 0) FROM daily_usage WHERE user_id = ?")
                .param(user)
                .query(BigDecimal.class)
                .single();
    }

    private static void until(java.util.function.BooleanSupplier done) {
        Instant deadline = Instant.now().plusSeconds(30);
        while (!done.getAsBoolean()) {
            assertThat(Instant.now()).isBefore(deadline);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    void successCompletesOnceAndKeepsMoneyInClearing() {
        UUID ref = order(100_000);
        BigDecimal clearing = balance(CLEARING);

        result(ref, "SUCCESS");
        until(() -> "COMPLETED".equals(status(ref)));
        result(ref, "SUCCESS");
        result(ref, "REJECTED"); // mâu thuẫn: chỉ ghi audit
        until(() -> audits(ref, "INTERBANK_RESULT_CONFLICT") == 1);

        assertThat(status(ref)).isEqualTo("COMPLETED");
        assertThat(balance(source.id())).isEqualByComparingTo("900000");
        assertThat(balance(CLEARING)).isEqualByComparingTo(clearing);
        assertThat(usedToday()).isEqualByComparingTo("100000");
        assertThat(audits(ref, "INTERBANK_COMPLETED")).isEqualTo(1);
    }

    @Test
    void rejectionRefundsExactlyOnceEvenIfSourceWasClosed() {
        BigDecimal clearing = balance(CLEARING);
        UUID ref = order(100_000);
        jdbc.sql("UPDATE account SET status = 'CLOSED' WHERE id = ?").param(source.id()).update();

        result(ref, "REJECTED");
        result(ref, "REJECTED");
        result(ref, "SUCCESS"); // đến sau cùng, cùng partition
        until(() -> audits(ref, "INTERBANK_RESULT_CONFLICT") == 1);

        assertThat(status(ref)).isEqualTo("FAILED");
        assertThat(balance(source.id())).isEqualByComparingTo("1000000");
        assertThat(balance(CLEARING)).isEqualByComparingTo(clearing);
        assertThat(usedToday()).isEqualByComparingTo("0");
        assertThat(audits(ref, "INTERBANK_REFUNDED")).isEqualTo(1);
        assertThat(refundDetail(ref)).isEqualTo("PARTNER_REJECTED:ACCOUNT_REJECTED");
        assertThat(entries(ref)).isEqualTo(4);
    }

    @Test
    void freeTextReasonIsNotCopiedIntoTheAudit() {
        UUID ref = order(1_000);

        result(ref, "REJECTED", "\"so tai khoan 1234567890\\n<script>\"");
        until(() -> "FAILED".equals(status(ref)));

        assertThat(refundDetail(ref)).isEqualTo("PARTNER_REJECTED");
    }

    /** Spy nằm sau proxy transaction: stub/verify trên spy, không qua proxy. */
    private AccountBalances spy() {
        return AopTestUtils.getUltimateTargetObject(balances);
    }

    @Test
    void aLockTimeoutWhileSettlingIsRetriedAndRefundsOnce() throws Exception {
        UUID ref = order(100_000);
        BigDecimal usedBefore = usedToday();
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var lock =
                    blocker.prepareStatement("SELECT 1 FROM account WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, source.id());
                lock.executeQuery();
            }
            result(ref, "REJECTED");
            // Qua hơn một lần lock_timeout (3 giây) và cả 3 lần thử lại mặc định không đủ chỗ
            // để tin vào DLT: lệnh vẫn PENDING, chưa hoàn gì.
            Thread.sleep(16_000);
            assertThat(status(ref)).isEqualTo("PENDING");
            assertThat(usedToday()).isEqualByComparingTo(usedBefore);
            verify(spy(), atLeast(2)).lockForUpdate(eq(source.id()), any());
            blocker.rollback();
        }

        until(() -> "FAILED".equals(status(ref)));

        assertThat(balance(source.id())).isEqualByComparingTo("1000000");
        assertThat(usedToday()).isEqualByComparingTo("0");
        assertThat(entries(ref)).isEqualTo(4);
        assertThat(audits(ref, "INTERBANK_REFUNDED")).isEqualTo(1);
    }

    @Test
    void aPermanentFailureMidRefundRollsBackAndGoesToDeadLetter() {
        BigDecimal clearing = balance(CLEARING);
        UUID ref = order(100_000);
        // Hỏng sau khi đã trả hạn mức, ghi bút toán đảo và ghi nợ tài khoản bù trừ.
        doThrow(new InvalidDataAccessResourceUsageException("broken"))
                .when(spy())
                .credit(eq(source.id()), any());

        result(ref, "REJECTED");
        assertDeadLettered(ref.toString());

        assertThat(status(ref)).isEqualTo("PENDING");
        assertThat(balance(source.id())).isEqualByComparingTo("900000");
        assertThat(balance(CLEARING)).isEqualByComparingTo(clearing.add(new BigDecimal("100000")));
        assertThat(usedToday()).isEqualByComparingTo("100000");
        assertThat(entries(ref)).isEqualTo(2);
        assertThat(audits(ref, "INTERBANK_REFUNDED")).isZero();
    }

    @Test
    void theSendCommandReachesKafkaKeyedByReference() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "corr-command-test");
        UUID ref;
        try {
            ref = order(1_000);
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }

        String value = consume("bank.interbank.command", ref.toString());

        var message = json.readTree(value);
        assertThat(message.get("ref").asString()).isEqualTo(ref.toString());
        assertThat(message.get("type").asString()).isEqualTo("SEND");
        assertThat(message.get("correlationId").asString()).isEqualTo("corr-command-test");
        assertThat(message.size()).isEqualTo(3);
    }

    @Test
    void malformedOrUnknownResultGoesToDeadLetterAndDoesNotBlock() {
        String bad = UUID.randomUUID().toString();
        publish(bad, "not-json");
        UUID unknown = UUID.randomUUID();
        result(unknown, "SUCCESS");

        assertDeadLettered(bad);
        assertDeadLettered(unknown.toString());
        UUID ref = order(1_000);
        result(ref, "SUCCESS");
        until(() -> "COMPLETED".equals(status(ref)));
    }

    private void assertDeadLettered(String key) {
        consume(TOPIC + ".DLT", key);
    }

    /** Giá trị của tin đầu tiên có key này; hỏng test nếu không thấy trong 30 giây. */
    private String consume(String topic, String key) {
        try (var consumer =
                new KafkaConsumer<String, String>(
                        Map.of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                KAFKA.getBootstrapServers(),
                                ConsumerConfig.GROUP_ID_CONFIG,
                                "test-" + UUID.randomUUID(),
                                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                                "earliest"),
                        new StringDeserializer(),
                        new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            Instant deadline = Instant.now().plusSeconds(30);
            while (Instant.now().isBefore(deadline)) {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    if (key.equals(record.key())) {
                        return record.value();
                    }
                }
            }
        }
        throw new AssertionError("no record on " + topic + " for " + key);
    }
}
