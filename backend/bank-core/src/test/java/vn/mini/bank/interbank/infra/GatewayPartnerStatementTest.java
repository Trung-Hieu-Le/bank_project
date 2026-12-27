package vn.mini.bank.interbank.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;
import vn.mini.bank.interbank.domain.InterbankException;

/** INT-04 phía bank-core: ký cả query, chỉ tin phản hồi có chữ ký. Gateway giả, dữ liệu giả. */
class GatewayPartnerStatementTest {

    private static final String KEY = "test-only-key-0123456789-abcdefghij";
    private static final HmacSigner SIGNER = new HmacSigner(KEY);
    private static final String BODY =
            "{\"items\":[{\"ref\":\"r1\",\"direction\":\"OUTBOUND\",\"bankCode\":\"DEMOB\","
                    + "\"amount\":\"1000\",\"result\":\"SUCCESS\",\"partnerTxnId\":\"P\","
                    + "\"at\":\"2026-12-25T01:00:00Z\"}]}";

    private final AtomicReference<String> correlation = new AtomicReference<>();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private volatile String reply = BODY;
    private volatile boolean sign = true;
    private HttpServer server;

    private GatewayPartnerStatement client() throws IOException {
        var verifier = new HmacVerifier(SIGNER, Clock.systemUTC());
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/internal/statement",
                exchange -> {
                    var headers = exchange.getRequestHeaders();
                    String path = exchange.getRequestURI().toString();
                    correlation.set(headers.getFirst("X-Correlation-Id"));
                    boolean valid =
                            verifier.verifyRequest(
                                    "GET",
                                    path,
                                    headers.getFirst(HmacSigner.TIMESTAMP_HEADER),
                                    headers.getFirst(HmacSigner.SIGNATURE_HEADER),
                                    new byte[0]);
                    int status = valid && path.endsWith("?date=2026-12-25") ? 200 : 401;
                    byte[] body = reply.getBytes(StandardCharsets.UTF_8);
                    long now = System.currentTimeMillis() / 1000;
                    if (sign) {
                        exchange.getResponseHeaders()
                                .add(HmacSigner.TIMESTAMP_HEADER, Long.toString(now));
                        exchange.getResponseHeaders()
                                .add(
                                        HmacSigner.SIGNATURE_HEADER,
                                        SIGNER.signResponse(status, path, now, body));
                    }
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.start();
        var gateway =
                new GatewayClient(
                        "http://127.0.0.1:" + server.getAddress().getPort(),
                        KEY,
                        Clock.systemUTC(),
                        Duration.ofSeconds(5),
                        new InterbankMetrics(registry));
        return new GatewayPartnerStatement(gateway, JsonMapper.builder().build());
    }

    @AfterEach
    void stop() {
        MDC.clear();
        server.stop(0);
    }

    @Test
    void signsTheQueryForwardsCorrelationIdAndReadsItems() throws IOException {
        var client = client();
        MDC.put("correlationId", "corr-1");

        var items = client.forDate(LocalDate.parse("2026-12-25"));

        assertThat(items)
                .singleElement()
                .satisfies(i -> {
                    assertThat(i.ref()).isEqualTo("r1");
                    assertThat(i.amount()).isEqualTo("1000");
                    assertThat(i.at()).isEqualTo("2026-12-25T01:00:00Z");
                });
        assertThat(correlation.get()).isEqualTo("corr-1");
        reply = "{}";
        assertThat(client.forDate(LocalDate.parse("2026-12-25"))).isEmpty();
    }

    @Test
    void unsignedReplyIsRefusedAndCounted() throws IOException {
        var client = client();
        sign = false;

        assertThatThrownBy(() -> client.forDate(LocalDate.parse("2026-12-25")))
                .isInstanceOf(InterbankException.class);
        assertThat(
                        registry.counter("interbank_security_total", "type", "SIGNATURE_INVALID")
                                .count())
                .isEqualTo(1);
    }
}
