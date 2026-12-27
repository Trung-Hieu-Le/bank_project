package vn.mini.bank.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;

/** INT-04 (FR-10) và correlationId (NFR-04): đối tác giả kiểm chữ ký cả query. Dữ liệu giả. */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.kafka.bootstrap-servers=127.0.0.1:1",
            "spring.kafka.listener.auto-startup=false",
            "spring.kafka.admin.auto-create=false"
        })
@ExtendWith(OutputCaptureExtension.class)
class StatementFlowTest {

    private static final String PARTNER_KEY = "test-only-partner-key-0123456789abcdef";
    private static final String INTERNAL_KEY = "test-only-internal-key-0123456789abcde";
    private static final String PATH = "/internal/statement?date=2026-12-25";

    private static final AtomicReference<String> CORRELATION = new AtomicReference<>();
    private static volatile boolean signReplies = true;
    private static final HttpServer PARTNER = partner();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add(
                "interbank.partner-url",
                () -> "http://127.0.0.1:" + PARTNER.getAddress().getPort());
        registry.add("interbank.partner-hmac-key", () -> PARTNER_KEY);
        registry.add("interbank.internal-hmac-key", () -> INTERNAL_KEY);
    }

    @LocalServerPort int port;

    private record Reply(int status, String body) {}

    @AfterEach
    void reset() {
        signReplies = true;
    }

    private Reply get(String path, String key) {
        long now = Instant.now().getEpochSecond();
        var request = RestClient.create("http://127.0.0.1:" + port).get().uri(path);
        request.header("X-Correlation-Id", "corr-statement-1");
        if (key != null) {
            request.header(HmacSigner.TIMESTAMP_HEADER, Long.toString(now))
                    .header(
                            HmacSigner.SIGNATURE_HEADER,
                            new HmacSigner(key).signRequest("GET", path, now, new byte[0]));
        }
        return request.exchange((req, res) ->
                new Reply(
                        res.getStatusCode().value(),
                        new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    @Test
    void forwardsTheSignedStatementWithCorrelationId() {
        var reply = get(PATH, INTERNAL_KEY);

        assertThat(reply.status()).isEqualTo(200);
        // Lớn hơn trần 16 KB của các phản hồi khác.
        assertThat(reply.body()).hasSizeGreaterThan(20_000).startsWith("{\"items\":");
        assertThat(CORRELATION.get()).isEqualTo("corr-statement-1");
    }

    @Test
    void refusesUnsignedCallsBadDatesAndUntrustedPartnerReplies(CapturedOutput output) {
        assertThat(get(PATH, null).status()).isEqualTo(401);
        assertThat(get(PATH, PARTNER_KEY).status()).isEqualTo(401);
        assertThat(get("/internal/statement?date=abc", INTERNAL_KEY).status()).isEqualTo(400);
        signReplies = false;
        assertThat(get(PATH, INTERNAL_KEY).status()).isEqualTo(503);
        assertThat(output.getAll().lines().filter(l -> l.contains("SIGNATURE_INVALID")))
                .anyMatch(l -> l.contains("corr-statement-1"));
    }

    private static HttpServer partner() {
        try {
            var signer = new HmacSigner(PARTNER_KEY);
            var verifier = new HmacVerifier(signer, Clock.systemUTC());
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext(
                    "/statement",
                    exchange -> {
                        var headers = exchange.getRequestHeaders();
                        String path = exchange.getRequestURI().toString();
                        CORRELATION.set(headers.getFirst("X-Correlation-Id"));
                        int status =
                                verifier.verifyRequest(
                                                "GET",
                                                path,
                                                headers.getFirst(HmacSigner.TIMESTAMP_HEADER),
                                                headers.getFirst(HmacSigner.SIGNATURE_HEADER),
                                                new byte[0])
                                        ? 200
                                        : 401;
                        byte[] body =
                                ("{\"items\":[{\"ref\":\"" + "x".repeat(30_000) + "\"}]}")
                                        .getBytes(StandardCharsets.UTF_8);
                        if (signReplies) {
                            long now = Instant.now().getEpochSecond();
                            exchange.getResponseHeaders()
                                    .add(HmacSigner.TIMESTAMP_HEADER, Long.toString(now));
                            exchange.getResponseHeaders()
                                    .add(
                                            HmacSigner.SIGNATURE_HEADER,
                                            signer.signResponse(status, path, now, body));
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
