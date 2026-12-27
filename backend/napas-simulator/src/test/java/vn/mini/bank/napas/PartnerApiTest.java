package vn.mini.bank.napas;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;

@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "napas.hmac-key=test-only-key-0123456789-abcdefghij",
            "napas.delay=300ms",
            "napas.no-reply-hold=300ms"
        })
class PartnerApiTest {

    private final HmacSigner signer = new HmacSigner("test-only-key-0123456789-abcdefghij");
    private final HmacVerifier verifier = new HmacVerifier(signer, Clock.systemUTC());

    @LocalServerPort int port;

    private record Reply(int status, String body, String timestamp, String signature) {}

    @AfterEach
    void reset() {
        scenario("SUCCESS");
    }

    @Test
    void responsesAreSignedIncludingErrors() {
        for (String path : new String[] {"/banks", "/transfers/unknown-ref"}) {
            Reply reply = get(path);
            assertThat(
                            verifier.verifyResponse(
                                    reply.status(),
                                    path,
                                    reply.timestamp(),
                                    reply.signature(),
                                    reply.body().getBytes(StandardCharsets.UTF_8)))
                    .isTrue();
        }
        assertThat(get("/transfers/unknown-ref").status()).isEqualTo(404);
    }

    @Test
    void unsignedWronglySignedOrStaleRequestIsRejected() {
        long now = Instant.now().getEpochSecond();
        long stale = now - 600;

        assertThat(send(HttpMethod.GET, "/banks", "", null, null).status()).isEqualTo(401);
        assertThat(send(HttpMethod.GET, "/banks", "", "" + now, "00").status()).isEqualTo(401);
        String old = signer.signRequest("GET", "/banks", stale, new byte[0]);
        assertThat(send(HttpMethod.GET, "/banks", "", "" + stale, old).status()).isEqualTo(401);
        assertThat(send(HttpMethod.GET, "/demo/../banks", "", null, null).status())
                .isNotEqualTo(200);
    }

    @Test
    void frameworkErrorsAreSignedToo() {
        long now = Instant.now().getEpochSecond();
        for (var probe : new String[][] {{"DELETE", "/banks"}, {"GET", "/nothing-here"}}) {
            String signature = signer.signRequest(probe[0], probe[1], now, new byte[0]);
            Reply reply = send(HttpMethod.valueOf(probe[0]), probe[1], "", "" + now, signature);

            assertThat(reply.status()).isIn(404, 405);
            assertThat(
                            verifier.verifyResponse(
                                    reply.status(),
                                    probe[1],
                                    reply.timestamp(),
                                    reply.signature(),
                                    reply.body().getBytes(StandardCharsets.UTF_8)))
                    .isTrue();
        }
    }

    @Test
    void bodyChangedAfterSigningOrTooLargeIsRejected() {
        long now = Instant.now().getEpochSecond();
        String signature =
                signer.signRequest(
                        "POST",
                        "/transfers",
                        now,
                        order("R1", "1").getBytes(StandardCharsets.UTF_8));

        assertThat(
                        send(HttpMethod.POST, "/transfers", order("R1", "9"), "" + now, signature)
                                .status())
                .isEqualTo(401);
        assertThat(post("/transfers", "x".repeat(5000)).status()).isEqualTo(413);
    }

    @Test
    void nameInquiry() {
        assertThat(post("/name-inquiry", inquiry("DEMOB", "1234567890")).body())
                .contains("NGUOI NHAN THU 7890");
        assertThat(post("/name-inquiry", inquiry("DEMOB", "000123456")).status()).isEqualTo(404);
        assertThat(post("/name-inquiry", inquiry("XXXX", "1234567890")).status()).isEqualTo(422);
        assertThat(post("/name-inquiry", inquiry("DEMOB", "12ab")).status()).isEqualTo(400);
    }

    @Test
    void sameRefIsExecutedOnceAndKeepsItsResult() {
        String ref = ref();
        Reply first = post("/transfers", order(ref, "150000"));
        scenario("REJECT");

        assertThat(first.body()).contains("\"result\":\"SUCCESS\"");
        assertThat(post("/transfers", order(ref, "150000")).body()).isEqualTo(first.body());
        assertThat(post("/transfers", order(ref, "999999")).status()).isEqualTo(409);
        assertThat(get("/transfers/" + ref).body()).isEqualTo(first.body());
    }

    @Test
    void rejectScenario() {
        scenario("REJECT");

        assertThat(post("/transfers", order(ref(), "150000")).body())
                .contains("REJECTED", "ACCOUNT_REJECTED");
    }

    @Test
    void delayScenarioRecordsThenAnswersLate() {
        scenario("DELAY");
        long start = System.nanoTime();

        Reply reply = post("/transfers", order(ref(), "150000"));

        assertThat(System.nanoTime() - start).isGreaterThanOrEqualTo(300_000_000L);
        assertThat(reply.body()).contains("SUCCESS");
    }

    @Test
    void noReplyScenarioDoesNotRecordTheTransfer() {
        scenario("NO_REPLY");
        String ref = ref();

        assertThat(post("/transfers", order(ref, "150000")).status()).isEqualTo(503);
        assertThat(get("/transfers/" + ref).status()).isEqualTo(404);
    }

    @Test
    void duplicateScenarioAnswersProcessingThenRepeatsSuccess() {
        scenario("DUPLICATE");
        String ref = ref();

        assertThat(post("/transfers", order(ref, "150000")).body()).contains("PROCESSING");
        Reply first = get("/transfers/" + ref);
        assertThat(first.body()).contains("SUCCESS");
        assertThat(get("/transfers/" + ref).body()).isEqualTo(first.body());
    }

    @Test
    void statementListsTodayTransfers() {
        String ref = ref();
        post("/transfers", order(ref, "150000"));
        String path = "/statement?date=" + LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));

        assertThat(get(path).body()).contains(ref, "OUTBOUND", "150000");
        assertThat(get("/statement?date=abc").status()).isEqualTo(400);
    }

    private static String ref() {
        return "T" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String inquiry(String bank, String account) {
        return "{\"bankCode\":\"%s\",\"accountNumber\":\"%s\"}".formatted(bank, account);
    }

    private static String order(String ref, String amount) {
        return ("{\"ref\":\"%s\",\"bankCode\":\"DEMOB\",\"accountNumber\":\"1234567890\","
                        + "\"amount\":\"%s\",\"note\":\"thu nghiem\"}")
                .formatted(ref, amount);
    }

    private void scenario(String name) {
        Reply reply =
                send(
                        HttpMethod.POST,
                        "/demo/scenario",
                        "{\"scenario\":\"" + name + "\"}",
                        null,
                        null);
        assertThat(reply.status()).isEqualTo(200);
    }

    private Reply get(String path) {
        return signed(HttpMethod.GET, path, "");
    }

    private Reply post(String path, String body) {
        return signed(HttpMethod.POST, path, body);
    }

    private Reply signed(HttpMethod method, String path, String body) {
        long now = Instant.now().getEpochSecond();
        String signature =
                signer.signRequest(method.name(), path, now, body.getBytes(StandardCharsets.UTF_8));
        return send(method, path, body, "" + now, signature);
    }

    private Reply send(
            HttpMethod method, String path, String body, String timestamp, String signature) {
        var spec =
                RestClient.create()
                        .method(method)
                        .uri(java.net.URI.create("http://127.0.0.1:" + port + path))
                        .contentType(MediaType.APPLICATION_JSON);
        if (timestamp != null) {
            spec.header(HmacSigner.TIMESTAMP_HEADER, timestamp)
                    .header(HmacSigner.SIGNATURE_HEADER, signature);
        }
        if (!body.isEmpty()) {
            spec.body(body.getBytes(StandardCharsets.UTF_8));
        }
        return spec.exchange((request, response) ->
                new Reply(
                        response.getStatusCode().value(),
                        new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8),
                        response.getHeaders().getFirst(HmacSigner.TIMESTAMP_HEADER),
                        response.getHeaders().getFirst(HmacSigner.SIGNATURE_HEADER)));
    }
}
