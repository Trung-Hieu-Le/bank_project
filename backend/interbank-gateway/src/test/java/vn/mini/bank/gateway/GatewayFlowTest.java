package vn.mini.bank.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;

/** T7: lệnh qua Kafka thật; bank-core và đối tác là server giả trả lời có ký. Dữ liệu giả. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class GatewayFlowTest {

    private static final String PARTNER_KEY = "test-only-partner-key-0123456789abcdef";
    private static final String INTERNAL_KEY = "test-only-internal-key-0123456789abcde";

    private record Stub(int status, String body, boolean signed) {}

    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.2.2");

    /** Khóa: {@code "METHOD path"}. Không khai báo thì trả 404 có chữ ký. */
    private static final Map<String, Stub> STUBS = new ConcurrentHashMap<>();

    private static final List<String> HITS = new CopyOnWriteArrayList<>();
    private static final List<String> CORRELATIONS = new CopyOnWriteArrayList<>();

    /** Lần gọi có thân gần nhất: chữ ký request có đúng khóa của bên nhận không, và thân. */
    private record Received(boolean signatureValid, String body) {}

    private static final Map<String, Received> RECEIVED = new ConcurrentHashMap<>();
    private static final HttpServer BANK = fake("bank", INTERNAL_KEY);
    private static final HttpServer PARTNER = fake("partner", PARTNER_KEY);

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("interbank.bank-url", () -> url(BANK));
        registry.add("interbank.partner-url", () -> url(PARTNER));
        registry.add("interbank.partner-hmac-key", () -> PARTNER_KEY);
        registry.add("interbank.internal-hmac-key", () -> INTERNAL_KEY);
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @LocalServerPort int port;

    @Test
    void successAndRejectionArePublishedWithPartnerReference() {
        UUID ok = order("PENDING");
        partner("POST /transfers", 200, reply(ok, "SUCCESS", "P-1"), true);
        send(ok, "SEND");
        assertThat(results(ok))
                .singleElement()
                .asString()
                .contains("\"outcome\":\"SUCCESS\"", "P-1");

        UUID rejected = order("PENDING");
        partner("POST /transfers", 200, reply(rejected, "REJECTED", "P-2"), true);
        send(rejected, "SEND");
        assertThat(results(rejected)).singleElement().asString().contains("REJECTED");
    }

    /** Không chắc chắn thì không phát kết quả: lệnh giữ PENDING ở bank-core. */
    @Test
    void uncertainAnswersPublishNothing() {
        UUID unsigned = order("PENDING");
        partner("POST /transfers", 200, reply(unsigned, "REJECTED", "P-3"), false);
        send(unsigned, "SEND");
        waitForHits("partner POST /transfers", 1);
        assertNoResult(unsigned);

        for (var stub :
                new Stub[] {
                    new Stub(200, "{\"ref\":\"other\",\"result\":\"REJECTED\"}", true),
                    new Stub(200, "{\"result\":\"PROCESSING\"}", true),
                    new Stub(401, "", true),
                    new Stub(429, "", true)
                }) {
            UUID ref = order("PENDING");
            STUBS.put("partner POST /transfers", stub);
            send(ref, "SEND");
            waitForHits("bank GET /internal/interbank/transfers/" + ref, 1);
            assertNoResult(ref);
        }
    }

    @Test
    void serverErrorIsTriedThreeTimesThenGivenUp() {
        UUID ref = order("PENDING");
        partner("POST /transfers", 503, "", true);
        int before = hits("partner POST /transfers");
        send(ref, "SEND");
        waitForHits("partner POST /transfers", before + 3);
        assertNoResult(ref);
        assertThat(hits("partner POST /transfers")).isEqualTo(before + 3);
    }

    @Test
    void inquiryResendsOnlyWhenPartnerNeverSawTheOrder() {
        UUID ref = order("PENDING");
        partner("POST /transfers", 200, reply(ref, "SUCCESS", "P-4"), true);
        send(ref, "INQUIRE");

        assertThat(results(ref)).hasSize(1);
        assertThat(HITS).contains("partner GET /transfers/" + ref);
    }

    @Test
    void finishedOrderIsNotSentAgain() {
        UUID ref = order("COMPLETED");
        int before = hits("partner POST /transfers");
        send(ref, "SEND");
        waitForHits("bank GET /internal/interbank/transfers/" + ref, 1);
        assertNoResult(ref);
        assertThat(hits("partner POST /transfers")).isEqualTo(before);
    }

    @Test
    void bankOutageIsRetriedUntilItRecovers() {
        UUID ref = UUID.randomUUID();
        String key = "bank GET /internal/interbank/transfers/" + ref;
        STUBS.put(key, new Stub(503, "", true));
        partner("POST /transfers", 200, reply(ref, "SUCCESS", "P-5"), true);
        send(ref, "SEND");
        waitForHits(key, 2);

        order(ref, "PENDING");
        assertThat(results(ref)).hasSize(1);
    }

    /** 503 rồi 500: lỗi đổi loại thì hết thử mãi, lệnh hỏng vào DLT và lệnh sau được xử lý. */
    @Test
    void aPoisonedOrderIsDeadLetteredAndDoesNotBlockItsPartition() {
        UUID poisoned = UUID.randomUUID();
        String key = "bank GET /internal/interbank/transfers/" + poisoned;
        STUBS.put(key, new Stub(503, "", true));
        UUID next = order("PENDING");
        partner("POST /transfers", 200, reply(next, "SUCCESS", "P-6"), true);
        sendToPartitionZero(poisoned);
        sendToPartitionZero(next);
        waitForHits(key, 2);

        STUBS.put(key, new Stub(500, "", true));

        assertThat(
                        read(
                                CommandListener.COMMAND_TOPIC + ".DLT",
                                poisoned.toString(),
                                Duration.ofSeconds(30)))
                .hasSize(1);
        assertThat(results(next)).hasSize(1);
        assertNoResult(poisoned);
    }

    @Test
    void anUnsignedBankReplyIsLoggedAsSecurityEventAndDeadLettered(CapturedOutput output) {
        UUID ref = UUID.randomUUID();
        String key = "bank GET /internal/interbank/transfers/" + ref;
        STUBS.put(key, new Stub(401, "", false));
        int before = hits("partner POST /transfers");

        send(ref, "SEND");

        assertThat(
                        read(
                                CommandListener.COMMAND_TOPIC + ".DLT",
                                ref.toString(),
                                Duration.ofSeconds(30)))
                .hasSize(1);
        assertThat(hits(key)).isEqualTo(4);
        assertThat(hits("partner POST /transfers")).isEqualTo(before);
        assertThat(output)
                .contains("security_event=SIGNATURE_INVALID source=bank ref=" + ref)
                .doesNotContain(INTERNAL_KEY, PARTNER_KEY);
    }

    @Test
    void inquiryUsesTheStoredResultWithoutSendingAgain() {
        UUID ref = order("PENDING");
        STUBS.put(
                "partner GET /transfers/" + ref, new Stub(200, reply(ref, "SUCCESS", "P-7"), true));
        int before = hits("partner POST /transfers");

        send(ref, "INQUIRE");

        assertThat(results(ref)).singleElement().asString().contains("SUCCESS", "P-7");
        assertThat(hits("partner POST /transfers")).isEqualTo(before);
    }

    /** NFR-04: cùng correlationId của lệnh tới bank-core, đối tác và log của gateway. */
    @Test
    void correlationIdTravelsToBankPartnerAndLogs(CapturedOutput output) {
        UUID ref = order("PENDING");
        partner("POST /transfers", 200, reply(ref, "SUCCESS", "P-8"), true);
        String correlationId = "trace-" + ref;

        kafka.send(
                CommandListener.COMMAND_TOPIC,
                ref.toString(),
                "{\"ref\":\"%s\",\"type\":\"SEND\",\"correlationId\":\"%s\"}"
                        .formatted(ref, correlationId));

        assertThat(results(ref)).singleElement().asString().contains(correlationId);
        assertThat(CORRELATIONS)
                .contains(
                        "bank GET /internal/interbank/transfers/" + ref + " " + correlationId,
                        "partner POST /transfers " + correlationId);
        assertThat(output.getAll().lines().filter(l -> l.contains(correlationId)))
                .anyMatch(l -> l.contains("interbank command ref=" + ref))
                .anyMatch(l -> l.contains("interbank result published ref=" + ref));
    }

    @Test
    void malformedCommandGoesToDeadLetterTopic() {
        String key = UUID.randomUUID().toString();
        kafka.send(CommandListener.COMMAND_TOPIC, key, "not-json");

        assertThat(read(CommandListener.COMMAND_TOPIC + ".DLT", key, Duration.ofSeconds(20)))
                .containsExactly("not-json");
    }

    @Test
    void nameInquiryNeedsSignatureAndMapsPartnerAnswers() {
        String body = "{\"bankCode\":\"DEMOB\",\"accountNumber\":\"1234567890\"}";
        assertThat(inquire(body, false)).startsWith("401");

        partner("POST /name-inquiry", 200, "{\"accountName\":\"NGUOI NHAN THU\"}", true);
        assertThat(inquire(body, true)).startsWith("200").contains("NGUOI NHAN THU");
        partner("POST /name-inquiry", 404, "{}", true);
        assertThat(inquire(body, true)).startsWith("404").contains("BENEFICIARY_NOT_FOUND");
        partner("POST /name-inquiry", 200, "{\"accountName\":\"X\"}", false);
        assertThat(inquire(body, true)).startsWith("503");
        assertThat(inquire("{\"bankCode\":\"x\",\"accountNumber\":\"1\"}", true)).startsWith("400");
    }

    private static final String INBOUND =
            "{\"bankCode\":\"DEMOB\",\"partnerTxnId\":\"NPI1\",\"accountNumber\":"
                    + "\"100000000001\",\"amount\":\"1000\",\"extra\":\"drop me\"}";

    private static final String BANK_INBOUND = "bank POST /internal/interbank/inbound";

    @Test
    void inboundIsForwardedWithTheInternalKeyAndTheReplyIsSigned() {
        STUBS.put(BANK_INBOUND, new Stub(200, "{\"result\":\"ACCEPTED\"}", true));
        long now = Instant.now().getEpochSecond();

        var reply = partnerCall(INBOUND, PARTNER_KEY, now, INBOUND);

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("\"result\":\"ACCEPTED\"");
        assertThat(reply.signatureValid()).isTrue();
        assertThat(RECEIVED.get(BANK_INBOUND).signatureValid()).isTrue();
        assertThat(RECEIVED.get(BANK_INBOUND).body())
                .contains("NPI1", "100000000001")
                .doesNotContain("drop me");
    }

    @Test
    void unsignedWrongKeyStaleOrTamperedInboundNeverReachesTheBank() {
        int before = hits(BANK_INBOUND);
        long now = Instant.now().getEpochSecond();

        assertThat(partnerCall(INBOUND, null, now, INBOUND).status()).isEqualTo(401);
        assertThat(partnerCall(INBOUND, INTERNAL_KEY, now, INBOUND).status()).isEqualTo(401);
        assertThat(partnerCall(INBOUND, PARTNER_KEY, now - 600, INBOUND).status()).isEqualTo(401);
        assertThat(
                        partnerCall(INBOUND.replace("1000\"", "9000\""), PARTNER_KEY, now, INBOUND)
                                .status())
                .isEqualTo(401);
        String large = "x".repeat(5000);
        assertThat(partnerCall(large, PARTNER_KEY, now, large).status()).isEqualTo(413);

        assertThat(hits(BANK_INBOUND)).isEqualTo(before);
    }

    @Test
    void inboundMapsBankAnswersAndFailsClosed() {
        long now = Instant.now().getEpochSecond();
        for (var expectation :
                new Object[][] {
                    {new Stub(409, "{}", true), 409},
                    {new Stub(400, "{}", true), 400},
                    {new Stub(401, "", true), 503},
                    {new Stub(500, "", true), 503},
                    {new Stub(200, "{\"result\":\"ACCEPTED\"}", false), 503},
                    {new Stub(200, "not-json", true), 503}
                }) {
            STUBS.put(BANK_INBOUND, (Stub) expectation[0]);
            int before = hits(BANK_INBOUND);
            var reply = partnerCall(INBOUND, PARTNER_KEY, now, INBOUND);

            assertThat(reply.status()).as("%s", expectation[0]).isEqualTo(expectation[1]);
            assertThat(reply.body()).doesNotContain("ACCEPTED");
            assertThat(reply.signatureValid()).isTrue();
            // Không retry ở gateway: đối tác gửi lại cùng mã.
            assertThat(hits(BANK_INBOUND)).isEqualTo(before + 1);
        }
        assertThat(partnerCall("not-json", PARTNER_KEY, now, "not-json").status()).isEqualTo(400);
    }

    /** Chuyển tiếp sẽ lỗi mã hóa và đối tác gửi lại mãi: trả 400 ngay. */
    @Test
    void inboundWithALoneSurrogateIsRefusedBeforeTheBank() {
        int before = hits(BANK_INBOUND);
        String broken = INBOUND.replace("NPI1", "a\\ud800");
        long now = Instant.now().getEpochSecond();

        assertThat(partnerCall(broken, PARTNER_KEY, now, broken).status()).isEqualTo(400);
        assertThat(hits(BANK_INBOUND)).isEqualTo(before);
    }

    private record PartnerReply(int status, String body, boolean signatureValid) {}

    /** Gọi {@code /partner/inbound}; {@code key} null là không ký. */
    private PartnerReply partnerCall(String body, String key, long at, String signedBody) {
        var request =
                RestClient.create("http://127.0.0.1:" + port)
                        .post()
                        .uri("/partner/inbound")
                        .contentType(MediaType.APPLICATION_JSON);
        if (key != null) {
            request.header(HmacSigner.TIMESTAMP_HEADER, Long.toString(at))
                    .header(
                            HmacSigner.SIGNATURE_HEADER,
                            new HmacSigner(key)
                                    .signRequest(
                                            "POST",
                                            "/partner/inbound",
                                            at,
                                            signedBody.getBytes(StandardCharsets.UTF_8)));
        }
        return request.body(body.getBytes(StandardCharsets.UTF_8))
                .exchange((req, res) -> {
                    int status = res.getStatusCode().value();
                    byte[] bytes = res.getBody().readAllBytes();
                    boolean valid =
                            new HmacVerifier(
                                            new HmacSigner(PARTNER_KEY),
                                            java.time.Clock.systemUTC())
                                    .verifyResponse(
                                            status,
                                            "/partner/inbound",
                                            res.getHeaders().getFirst(HmacSigner.TIMESTAMP_HEADER),
                                            res.getHeaders().getFirst(HmacSigner.SIGNATURE_HEADER),
                                            bytes);
                    return new PartnerReply(
                            status, new String(bytes, StandardCharsets.UTF_8), valid);
                });
    }

    private String inquire(String body, boolean signed) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        long now = Instant.now().getEpochSecond();
        String signature =
                new HmacSigner(signed ? INTERNAL_KEY : PARTNER_KEY)
                        .signRequest("POST", "/internal/name-inquiry", now, bytes);
        return RestClient.create("http://127.0.0.1:" + port)
                .post()
                .uri("/internal/name-inquiry")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HmacSigner.TIMESTAMP_HEADER, Long.toString(now))
                .header(HmacSigner.SIGNATURE_HEADER, signature)
                .body(bytes)
                .exchange((request, response) ->
                        response.getStatusCode().value()
                                + " "
                                + new String(
                                        response.getBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    private void send(UUID ref, String type) {
        kafka.send(
                CommandListener.COMMAND_TOPIC,
                ref.toString(),
                "{\"ref\":\"%s\",\"type\":\"%s\",\"correlationId\":\"c1\"}".formatted(ref, type));
    }

    private void sendToPartitionZero(UUID ref) {
        kafka.send(
                CommandListener.COMMAND_TOPIC,
                0,
                ref.toString(),
                "{\"ref\":\"%s\",\"type\":\"SEND\",\"correlationId\":\"c1\"}".formatted(ref));
    }

    private static UUID order(String status) {
        UUID ref = UUID.randomUUID();
        order(ref, status);
        return ref;
    }

    private static void order(UUID ref, String status) {
        STUBS.put(
                "bank GET /internal/interbank/transfers/" + ref,
                new Stub(
                        200,
                        ("{\"ref\":\"%s\",\"status\":\"%s\",\"bankCode\":\"DEMOB\","
                                        + "\"accountNumber\":\"1234567890\",\"amount\":\"1000\"}")
                                .formatted(ref, status),
                        true));
    }

    private static void partner(String call, int status, String body, boolean signed) {
        STUBS.put("partner " + call, new Stub(status, body, signed));
    }

    private static String reply(UUID ref, String result, String txn) {
        return "{\"ref\":\"%s\",\"result\":\"%s\",\"partnerTxnId\":\"%s\"}"
                .formatted(ref, result, txn);
    }

    private static int hits(String call) {
        return (int) HITS.stream().filter(call::equals).count();
    }

    private static void waitForHits(String call, int expected) {
        Instant deadline = Instant.now().plusSeconds(20);
        while (hits(call) < expected) {
            assertThat(Instant.now()).as("waiting for %s, got %s", call, HITS).isBefore(deadline);
            pause();
        }
    }

    private List<String> results(UUID ref) {
        return read(CommandListener.RESULT_TOPIC, ref.toString(), Duration.ofSeconds(20));
    }

    private void assertNoResult(UUID ref) {
        assertThat(read(CommandListener.RESULT_TOPIC, ref.toString(), Duration.ofSeconds(3)))
                .isEmpty();
    }

    /** Đọc từ đầu topic, dừng khi thấy key hoặc hết thời gian. */
    private static List<String> read(String topic, String key, Duration timeout) {
        var found = new ArrayList<String>();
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
            Instant deadline = Instant.now().plus(timeout);
            while (found.isEmpty() && Instant.now().isBefore(deadline)) {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    if (key.equals(record.key())) {
                        found.add(record.value());
                    }
                }
            }
        }
        return found;
    }

    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static HttpServer fake(String name, String key) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/", exchange -> answer(name, new HmacSigner(key), exchange));
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void answer(String name, HmacSigner signer, HttpExchange exchange)
            throws IOException {
        byte[] requestBody = exchange.getRequestBody().readAllBytes();
        String path = exchange.getRequestURI().getRawPath();
        String call = name + " " + exchange.getRequestMethod() + " " + path;
        String timestamp = exchange.getRequestHeaders().getFirst(HmacSigner.TIMESTAMP_HEADER);
        boolean signatureValid =
                timestamp != null
                        && signer.signRequest(
                                        exchange.getRequestMethod(),
                                        path,
                                        Long.parseLong(timestamp),
                                        requestBody)
                                .equals(
                                        exchange.getRequestHeaders()
                                                .getFirst(HmacSigner.SIGNATURE_HEADER));
        RECEIVED.put(
                call,
                new Received(signatureValid, new String(requestBody, StandardCharsets.UTF_8)));
        HITS.add(call);
        CORRELATIONS.add(call + " " + exchange.getRequestHeaders().getFirst("X-Correlation-Id"));
        Stub stub = STUBS.getOrDefault(call, new Stub(404, "{}", true));
        byte[] body = stub.body().getBytes(StandardCharsets.UTF_8);
        if (stub.signed()) {
            long now = Instant.now().getEpochSecond();
            exchange.getResponseHeaders().add(HmacSigner.TIMESTAMP_HEADER, Long.toString(now));
            exchange.getResponseHeaders()
                    .add(
                            HmacSigner.SIGNATURE_HEADER,
                            signer.signResponse(stub.status(), path, now, body));
        }
        exchange.sendResponseHeaders(stub.status(), body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
