package vn.mini.bank.transfer.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.TransferFixtures.Acct;

/**
 * T10 (FR-09, ADR-0012/0014): lệnh hoàn tất → outbox → Kafka (key = transferId) → consumer ghi
 * thông báo đúng một lần dù nhận trùng; tin lỗi vào DLT. Kafka thật qua Testcontainers.
 */
@SpringBootTest(properties = "iam.bcrypt-cost=4")
class TransferKafkaOutboxTest extends AbstractContainerTest {

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.2.2");
    static final String TOPIC = "bank.transfer.completed";

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry r) {
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("transfer.events.kafka-enabled", () -> "true");
        r.add("transfer.events.retry-interval-seconds", () -> "1");
        r.add("transfer.events.retry-older-than-seconds", () -> "0");
        // Chỉ rút ngắn chu kỳ kiểm; ngưỡng "kẹt" lấy từ application.yml.
        r.add("spring.modulith.events.staleness.check-interval", () -> "1s");
    }

    @Autowired TransferService service;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired io.micrometer.core.instrument.MeterRegistry meters;

    TransferFixtures fx;
    Acct src;
    Acct dst;

    @BeforeEach
    void setUp() {
        fx = new TransferFixtures(jdbc, seeder);
        src = fx.account(fx.user(), 5_000_000);
        dst = fx.account(fx.user(), 0);
    }

    private UUID transferOnce(long amount) {
        var cmd =
                new CreateTransferCommand(
                        src.owner(),
                        "key-" + UUID.randomUUID(),
                        src.id(),
                        dst.number(),
                        Money.vnd(amount),
                        "test",
                        "203.0.113.5");
        return service.create(cmd).view().transferRef();
    }

    private KafkaConsumer<String, byte[]> consumer(String topic) {
        var c =
                new KafkaConsumer<>(
                        Map.<String, Object>of(
                                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                KAFKA.getBootstrapServers(),
                                ConsumerConfig.GROUP_ID_CONFIG,
                                "probe-" + UUID.randomUUID(),
                                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                                "earliest"),
                        new StringDeserializer(),
                        new ByteArrayDeserializer());
        c.subscribe(List.of(topic));
        return c;
    }

    @Test
    void publishesKeyedEventAndConsumerIsIdempotent() {
        UUID ref = transferOnce(1_000_000);
        var payload = new java.util.concurrent.atomic.AtomicReference<byte[]>();

        try (var probe = consumer(TOPIC)) {
            await().atMost(Duration.ofSeconds(30))
                    .untilAsserted(() -> {
                        ConsumerRecord<String, byte[]> hit = null;
                        for (var rec : probe.poll(Duration.ofMillis(500))) {
                            if (ref.toString().equals(rec.key())) {
                                hit = rec;
                            }
                        }
                        assertThat(hit).as("event for %s", ref).isNotNull();
                        String json = new String(hit.value(), StandardCharsets.UTF_8);
                        assertThat(json).contains(ref.toString());
                        // ADR-0001: số tiền là chuỗi, không phải số JSON (hợp đồng EVT-01)
                        assertThat(json)
                                .contains("\"amount\":\"1000000\"")
                                .contains("\"currency\":\"VND\"");
                        // payload không chứa số tài khoản đầy đủ
                        assertThat(json).doesNotContain(src.number(), dst.number());
                        // số dư sau giao dịch và nội dung đi trong sự kiện (chuỗi)
                        assertThat(json)
                                .contains("\"sourceBalanceAfter\":\"4000000\"")
                                .contains("\"destinationBalanceAfter\":\"1000000\"")
                                .contains("\"note\":\"test\"");
                        payload.set(hit.value());
                    });
        }

        awaitNotification(ref, 2);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM notification WHERE transfer_id = ? AND"
                                        + " note = 'test' AND ((direction = 'DEBIT' AND"
                                        + " balance_after = 4000000) OR (direction = 'CREDIT' AND"
                                        + " balance_after = 1000000))",
                                ref))
                .isEqualTo(2);
        // Bật Kafka thì không có đường trong process
        assertThat(context.getBeanNamesForType(Object.class))
                .noneMatch(n -> n.toLowerCase().startsWith("inprocess"));

        // Giao trùng (at-least-once): cùng nội dung gửi lại → consumer phải THẤY bản trùng, bỏ qua
        // và không đẩy sang DLT.
        double dupBefore = meters.counter("notification_duplicate_total").count();
        try (var p = rawProducer()) {
            p.send(new ProducerRecord<>(TOPIC, ref.toString(), payload.get()));
            p.flush();
        }
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() ->
                        assertThat(meters.counter("notification_duplicate_total").count())
                                .isGreaterThan(dupBefore));
        assertThat(fx.count("SELECT count(*) FROM notification WHERE transfer_id = ?", ref))
                .isEqualTo(2);
        try (var dlt = consumer(TOPIC + ".DLT")) {
            for (int i = 0; i < 6; i++) {
                for (var rec : dlt.poll(Duration.ofMillis(500))) {
                    assertThat(rec.key()).isNotEqualTo(ref.toString());
                }
            }
        }
    }

    @Test
    void outboxRetrierDeliversEventsAfterKafkaOutage() {
        var docker = KAFKA.getDockerClient();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        UUID ref;
        try {
            ref = transferOnce(500_000); // gửi Kafka thất bại, sự kiện ở lại outbox
            assertThat(
                            fx.count(
                                    "SELECT count(*) FROM event_publication WHERE"
                                            + " serialized_event LIKE ? AND completion_date IS NULL",
                                    "%" + ref + "%"))
                    .isEqualTo(1);
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        // Broker trở lại: OutboxRetrier phát lại, consumer ghi thông báo, outbox hoàn tất.
        awaitNotification(ref, 2);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() ->
                        assertThat(
                                        fx.count(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " serialized_event LIKE ? AND"
                                                        + " completion_date IS NULL",
                                                "%" + ref + "%"))
                                .isZero());
    }

    @Test
    void publicationStuckInResubmittedIsDeliveredAgain() {
        UUID ref = transferOnce(300_000);
        awaitNotification(ref, 2);
        String pattern = "%" + ref + "%";
        String done =
                "SELECT count(*) FROM event_publication WHERE serialized_event LIKE ?"
                        + " AND completion_date IS NOT NULL";
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(fx.count(done, pattern)).isEqualTo(1));
        // Giả lập tiến trình chết giữa lúc gửi lại: dòng nằm ở RESUBMITTED, chưa hoàn tất.
        jdbc.sql(
                        "UPDATE event_publication SET status = 'RESUBMITTED', completion_date ="
                                + " NULL, publication_date = now() - interval '1 hour',"
                                + " last_resubmission_date = now() - interval '1 hour'"
                                + " WHERE serialized_event LIKE :p")
                .param("p", pattern)
                .update();

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(fx.count(done, pattern)).isEqualTo(1));
    }

    @Test
    void malformedMessageGoesToDeadLetterTopic() {
        String key = "poison-" + UUID.randomUUID();
        try (var p = rawProducer()) {
            p.send(new ProducerRecord<>(TOPIC, key, "not-json".getBytes(StandardCharsets.UTF_8)));
            p.flush();
        }
        try (var probe = consumer(TOPIC + ".DLT")) {
            await().atMost(Duration.ofSeconds(45))
                    .untilAsserted(() -> {
                        boolean found = false;
                        for (var rec : probe.poll(Duration.ofMillis(500))) {
                            found |= key.equals(rec.key());
                        }
                        assertThat(found).isTrue();
                    });
        }
    }

    /** Sự kiện cũ (trước khi có số dư và nội dung) vẫn tạo đủ thông báo. */
    @Test
    void messageWithoutTheNewFieldsStillCreatesNotifications() {
        UUID ref =
                jdbc.sql(
                                "SELECT id FROM transfer WHERE destination_account_id = :a AND"
                                        + " initiator_user_id IS NULL")
                        .param("a", src.id())
                        .query(UUID.class)
                        .single();
        String old =
                ("{\"transferId\":\"%s\",\"sourceAccountId\":\"%s\",\"destinationAccountId\":\"%s\","
                                + "\"amount\":\"1000\",\"currency\":\"VND\","
                                + "\"completedAt\":\"2026-12-01T00:00:00Z\"}")
                        .formatted(ref, src.id(), dst.id());
        try (var p = rawProducer()) {
            p.send(
                    new ProducerRecord<>(
                            TOPIC, ref.toString(), old.getBytes(StandardCharsets.UTF_8)));
            p.flush();
        }

        awaitNotification(ref, 2);
        assertThat(
                        fx.count(
                                "SELECT count(*) FROM notification WHERE transfer_id = ? AND"
                                        + " balance_after IS NULL AND note IS NULL",
                                ref))
                .isEqualTo(2);
    }

    private void awaitNotification(UUID ref, long expected) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() ->
                        assertThat(
                                        fx.count(
                                                "SELECT count(*) FROM notification WHERE"
                                                        + " transfer_id = ?",
                                                ref))
                                .isEqualTo(expected));
    }

    private KafkaProducer<String, byte[]> rawProducer() {
        return new KafkaProducer<>(
                Map.<String, Object>of(
                        ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()),
                new StringSerializer(),
                new ByteArraySerializer());
    }
}
