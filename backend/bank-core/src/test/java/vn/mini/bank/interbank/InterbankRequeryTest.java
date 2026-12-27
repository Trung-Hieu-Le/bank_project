package vn.mini.bank.interbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import javax.sql.DataSource;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.interbank.application.CreateOutboundCommand;
import vn.mini.bank.interbank.application.OutboundTransferService;
import vn.mini.bank.interbank.application.RequeryJob;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** T9 (FR-08, DD §6.4): truy vấn lại lệnh PENDING, không bao giờ tự hoàn tiền. Dữ liệu giả. */
@SpringBootTest(
        properties = {
            "iam.bcrypt-cost=4",
            "interbank.enabled=true",
            "interbank.internal-hmac-key=test-only-key-0123456789-abcdefghij",
            "transfer.events.kafka-enabled=true"
        })
@ActiveProfiles("test")
class InterbankRequeryTest extends AbstractContainerTest {

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.2.2");

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired OutboundTransferService service;
    @Autowired RequeryJob job;
    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired DataSource dataSource;
    @MockitoBean BeneficiaryDirectory directory;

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

    /** Đẩy hạn về quá khứ xa: lệnh của test này đứng đầu hàng dù DB dùng chung. */
    private void makeDue(UUID ref) {
        jdbc.sql(
                        "UPDATE interbank_transfer SET next_query_at = TIMESTAMPTZ '2000-01-01'"
                                + " WHERE id = ?")
                .param(ref)
                .update();
    }

    private int attempts(UUID ref) {
        return jdbc.sql("SELECT query_attempts FROM interbank_transfer WHERE id = ?")
                .param(ref)
                .query(Integer.class)
                .single();
    }

    private Instant nextQueryAt(UUID ref) {
        return jdbc.sql("SELECT next_query_at FROM interbank_transfer WHERE id = ?")
                .param(ref)
                .query(Timestamp.class)
                .single()
                .toInstant();
    }

    private boolean manualReview(UUID ref) {
        return jdbc.sql("SELECT manual_review FROM interbank_transfer WHERE id = ?")
                .param(ref)
                .query(Boolean.class)
                .single();
    }

    /** NFR-04: job chạy nền dùng lại correlationId của request đã tạo lệnh. */
    @Test
    void inquiryKeepsTheCorrelationIdOfTheRequestThatCreatedTheOrder() {
        String correlationId = "trace-" + UUID.randomUUID();
        MDC.put("correlationId", correlationId);
        UUID ref;
        try {
            ref = order(100_000);
        } finally {
            MDC.remove("correlationId");
        }
        makeDue(ref);

        job.sweep();

        assertThat(
                        jdbc.sql(
                                        "SELECT count(*) FROM event_publication WHERE"
                                                + " serialized_event LIKE ? AND serialized_event"
                                                + " LIKE '%INQUIRE%' AND serialized_event LIKE ?")
                                .param(1, "%" + ref + "%")
                                .param(2, "%" + correlationId + "%")
                                .query(Long.class)
                                .single())
                .isEqualTo(1);
    }

    private String status(UUID ref) {
        return jdbc.sql("SELECT status FROM interbank_transfer WHERE id = ?")
                .param(ref)
                .query(String.class)
                .single();
    }

    private long inquiries(UUID ref) {
        return fx.count(
                "SELECT count(*) FROM event_publication WHERE serialized_event LIKE ? AND"
                        + " serialized_event LIKE '%INQUIRE%'",
                "%" + ref + "%");
    }

    private long entries(UUID ref) {
        return fx.count("SELECT count(*) FROM ledger_entry WHERE interbank_transfer_id = ?", ref);
    }

    private BigDecimal usedToday() {
        return jdbc.sql("SELECT coalesce(sum(amount), 0) FROM daily_usage WHERE user_id = ?")
                .param(user)
                .query(BigDecimal.class)
                .single();
    }

    @Test
    void anOrderNotYetDueIsLeftAlone() {
        UUID ref = order(1_000);

        job.sweep();

        assertThat(attempts(ref)).isZero();
        assertThat(inquiries(ref)).isZero();
    }

    @Test
    void attemptsBackOffThenManualReviewAndTheMoneyIsNeverRefunded() {
        UUID ref = order(100_000);
        long[] delays = {60, 120, 240, 480, 600, 600, 600, 600, 600, 600};

        for (int i = 0; i < delays.length; i++) {
            makeDue(ref);
            Instant before = Instant.now();
            job.sweep();
            assertThat(attempts(ref)).isEqualTo(i + 1);
            assertThat(nextQueryAt(ref))
                    .isBetween(
                            before.plusSeconds(delays[i] - 1),
                            Instant.now().plusSeconds(delays[i] + 1));
            assertThat(manualReview(ref)).isFalse();
        }
        assertThat(inquiries(ref)).isEqualTo(10);

        makeDue(ref);
        job.sweep();
        assertThat(manualReview(ref)).isTrue();
        makeDue(ref);
        job.sweep();

        assertThat(inquiries(ref)).isEqualTo(10);
        assertThat(attempts(ref)).isEqualTo(10);
        assertThat(status(ref)).isEqualTo("PENDING");
        assertThat(fx.balance(source.id())).isEqualByComparingTo("900000");
        assertThat(usedToday()).isEqualByComparingTo("100000");
        assertThat(entries(ref)).isEqualTo(2);
    }

    @Test
    void concurrentRunsPublishOneInquiryPerDueOrder() throws Exception {
        List<UUID> refs = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            refs.add(order(1_000));
        }
        refs.forEach(this::makeDue);

        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Callable<Integer>> runs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                runs.add(() -> {
                    start.await();
                    return job.sweep();
                });
            }
            var futures = runs.stream().map(pool::submit).toList();
            start.countDown();
            for (var f : futures) {
                f.get();
            }
        }

        assertThat(refs)
                .allSatisfy(ref -> {
                    assertThat(attempts(ref)).isEqualTo(1);
                    assertThat(inquiries(ref)).isEqualTo(1);
                });
    }

    @Test
    void anOrderLockedByAnotherInstanceIsSkippedNotWaitedFor() throws Exception {
        UUID ref = order(1_000);
        makeDue(ref);
        try (var other = dataSource.getConnection()) {
            other.setAutoCommit(false);
            try (var lock =
                    other.prepareStatement(
                            "SELECT 1 FROM interbank_transfer WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, ref);
                lock.executeQuery();
            }
            job.sweep();
            assertThat(inquiries(ref)).isZero();
            other.rollback();
        }

        job.sweep();

        assertThat(inquiries(ref)).isEqualTo(1);
    }

    @Test
    void theInquiryReachesKafkaKeyedByReference() {
        UUID ref = order(1_000);
        makeDue(ref);

        job.sweep();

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
            consumer.subscribe(List.of(InterbankCommand.TOPIC));
            Instant deadline = Instant.now().plusSeconds(30);
            boolean seen = false;
            while (!seen && Instant.now().isBefore(deadline)) {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    seen |=
                            ref.toString().equals(record.key())
                                    && "INQUIRE"
                                            .equals(
                                                    json.readTree(record.value())
                                                            .get("type")
                                                            .asString());
                }
            }
            assertThat(seen).isTrue();
        }
    }

    @Test
    void aLateResultAfterManualReviewStillSettlesExactlyOnce() {
        UUID ref = order(100_000);
        jdbc.sql("UPDATE interbank_transfer SET query_attempts = 10 WHERE id = ?")
                .param(ref)
                .update();
        makeDue(ref);
        job.sweep();
        assertThat(manualReview(ref)).isTrue();

        reject(ref);
        reject(ref);
        // Cùng partition: kết quả mâu thuẫn đến sau cùng, ghi audit nghĩa là hai tin trước đã xử
        // lý.
        result(ref, "SUCCESS");
        Instant deadline = Instant.now().plusSeconds(30);
        while (fx.count(
                        "SELECT count(*) FROM audit_log WHERE interbank_transfer_id = ? AND"
                                + " event_type = 'INTERBANK_RESULT_CONFLICT'",
                        ref)
                == 0) {
            assertThat(Instant.now()).isBefore(deadline);
            pause();
        }

        assertThat(status(ref)).isEqualTo("FAILED");
        assertThat(fx.balance(source.id())).isEqualByComparingTo("1000000");
        assertThat(usedToday()).isEqualByComparingTo("0");
        assertThat(entries(ref)).isEqualTo(4);
    }

    private void reject(UUID ref) {
        result(ref, "REJECTED");
    }

    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private void result(UUID ref, String outcome) {
        kafka.send(
                        "bank.interbank.result",
                        ref.toString(),
                        ("{\"ref\":\"%s\",\"outcome\":\"%s\",\"partnerTxnId\":\"P-late\"}")
                                .formatted(ref, outcome)
                                .getBytes(StandardCharsets.UTF_8))
                .join();
    }
}
