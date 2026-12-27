package vn.mini.bank.napas;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;

/** EXT-03 lệnh đến: gateway là server giả, kiểm chữ ký đối tác. Dữ liệu giả. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class InboundDemoTest {

    private static final String KEY = "test-only-key-0123456789-abcdefghij";
    private static final HmacSigner SIGNER = new HmacSigner(KEY);

    private static final List<String> RECEIVED = new CopyOnWriteArrayList<>();
    private static volatile boolean signReplies = true;
    private static final java.util.concurrent.atomic.AtomicReference<String> CORRELATION =
            new java.util.concurrent.atomic.AtomicReference<>();
    private static final HttpServer GATEWAY = gateway();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("napas.hmac-key", () -> KEY);
        registry.add(
                "napas.gateway-url", () -> "http://127.0.0.1:" + GATEWAY.getAddress().getPort());
    }

    @LocalServerPort int port;

    @AfterEach
    void reset() {
        signReplies = true;
        RECEIVED.clear();
        demo("/demo/scenario", "{\"scenario\":\"SUCCESS\"}");
    }

    private static final String ORDER =
            "{\"accountNumber\":\"100000000001\",\"amount\":\"200000\",\"note\":\"thu\"}";

    @Test
    void sendsASignedInboundTransferWithANewTxnId() {
        String reply = demo("/demo/inbound", ORDER);

        assertThat(reply).startsWith("200").contains("\"result\":\"ACCEPTED\"", "NPI");
        assertThat(RECEIVED)
                .singleElement()
                .asString()
                .contains("\"bankCode\":\"DEMOB\"", "100000000001", "200000", "NPI");
    }

    @Test
    void duplicateScenarioSendsTheSameTransferTwice() {
        demo("/demo/scenario", "{\"scenario\":\"DUPLICATE\"}");

        demo("/demo/inbound", ORDER);

        assertThat(RECEIVED).hasSize(2);
        assertThat(RECEIVED.get(0)).isEqualTo(RECEIVED.get(1));
    }

    @Test
    void aChosenTxnIdIsReusedForARetry() {
        String order = ORDER.replace("{", "{\"partnerTxnId\":\"RETRY-1\",");

        demo("/demo/inbound", order);
        demo("/demo/inbound", order);

        assertThat(RECEIVED).hasSize(2).allMatch(body -> body.contains("RETRY-1"));
    }

    @Test
    void anUnsignedReplyIsNotTrusted() {
        signReplies = false;

        assertThat(demo("/demo/inbound", ORDER))
                .contains("UNTRUSTED_REPLY")
                .doesNotContain("ACCEPTED");
    }

    /** Lệnh đến nằm trong sao kê của đối tác; correlationId đi cùng tới gateway. */
    @Test
    void inboundTransfersAreInTheStatementOnce() {
        String txn = "STMT-" + System.nanoTime();
        String order = ORDER.replace("{", "{\"partnerTxnId\":\"" + txn + "\",");
        signReplies = false;
        demo("/demo/inbound", order);
        assertThat(line(txn)).contains("\"result\":\"PROCESSING\"", "\"direction\":\"INBOUND\"");

        signReplies = true;
        demo("/demo/inbound", order);
        demo("/demo/inbound", order);

        assertThat(statement()).containsOnlyOnce(txn).doesNotContain("100000000001");
        assertThat(line(txn))
                .contains("\"result\":\"SUCCESS\"", "\"bankCode\":\"DEMOB\"", "200000");
        assertThat(CORRELATION.get()).isEqualTo("corr-inbound-1");
    }

    /** Đúng một dòng sao kê của mã này (kho giả giữ cả lệnh của test khác). */
    private String line(String txn) {
        return java.util.Arrays.stream(statement().split("\\},\\{"))
                .filter(item -> item.contains(txn))
                .findFirst()
                .orElseThrow();
    }

    private String statement() {
        String path =
                "/statement?date="
                        + java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        long now = Instant.now().getEpochSecond();
        return RestClient.create("http://127.0.0.1:" + port)
                .get()
                .uri(path)
                .header(HmacSigner.TIMESTAMP_HEADER, Long.toString(now))
                .header(
                        HmacSigner.SIGNATURE_HEADER,
                        SIGNER.signRequest("GET", path, now, new byte[0]))
                .retrieve()
                .body(String.class);
    }

    @Test
    void invalidInputIsNotSent() {
        for (String bad :
                new String[] {
                    ORDER.replace("200000", "-1"),
                    ORDER.replace("100000000001", "abc"),
                    "{\"amount\":\"1\"}"
                }) {
            assertThat(demo("/demo/inbound", bad)).startsWith("400");
        }
        assertThat(RECEIVED).isEmpty();
    }

    private String demo(String path, String body) {
        return RestClient.create("http://127.0.0.1:" + port)
                .post()
                .uri(path)
                .header("X-Correlation-Id", "corr-inbound-1")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange((request, response) ->
                        response.getStatusCode().value()
                                + " "
                                + new String(
                                        response.getBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    private static HttpServer gateway() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            var verifier = new HmacVerifier(SIGNER, Clock.systemUTC());
            server.createContext(
                    "/partner/inbound",
                    exchange -> {
                        byte[] request = exchange.getRequestBody().readAllBytes();
                        var headers = exchange.getRequestHeaders();
                        CORRELATION.set(headers.getFirst("X-Correlation-Id"));
                        int status =
                                verifier.verifyRequest(
                                                "POST",
                                                "/partner/inbound",
                                                headers.getFirst(HmacSigner.TIMESTAMP_HEADER),
                                                headers.getFirst(HmacSigner.SIGNATURE_HEADER),
                                                request)
                                        ? 200
                                        : 401;
                        if (status == 200) {
                            RECEIVED.add(new String(request, StandardCharsets.UTF_8));
                        }
                        byte[] body = "{\"result\":\"ACCEPTED\"}".getBytes(StandardCharsets.UTF_8);
                        if (signReplies) {
                            long now = Instant.now().getEpochSecond();
                            exchange.getResponseHeaders()
                                    .add(HmacSigner.TIMESTAMP_HEADER, Long.toString(now));
                            exchange.getResponseHeaders()
                                    .add(
                                            HmacSigner.SIGNATURE_HEADER,
                                            SIGNER.signResponse(
                                                    status, "/partner/inbound", now, body));
                        }
                        exchange.sendResponseHeaders(status, body.length);
                        exchange.getResponseBody().write(body);
                        exchange.close();
                    });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
