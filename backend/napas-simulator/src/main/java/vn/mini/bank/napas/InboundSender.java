package vn.mini.bank.napas;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;
import vn.mini.bank.common.web.CorrelationIdFilter;

/**
 * Đối tác gọi lệnh đến vào gateway (EXT-02), ký bằng khóa đối tác. Chỉ tin phản hồi có chữ ký đúng;
 * không tự gửi lại: muốn gửi lại thì dùng cùng {@code partnerTxnId}.
 */
@Component
class InboundSender {

    record Inbound(
            String bankCode,
            String partnerTxnId,
            String accountNumber,
            String amount,
            String note,
            String senderName) {}

    /** {@code status} 0 = không nhận được phản hồi: chưa biết kết quả, không phải thất bại. */
    record Attempt(int status, String result, String reasonCode, String error) {}

    private record Body(String result, String reasonCode, String code) {}

    private record Raw(int status, byte[] body, String timestamp, String signature) {}

    private static final Logger log = LoggerFactory.getLogger(InboundSender.class);
    private static final String PATH = "/partner/inbound";
    private static final int MAX_REPLY_BYTES = 16 * 1024;

    private final RestClient client;
    private final URI url;
    private final HmacSigner signer;
    private final HmacVerifier verifier;
    private final JsonMapper json;
    private final Clock clock = Clock.systemUTC();

    InboundSender(
            @Value("${napas.gateway-url}") String gatewayUrl,
            @Value("${napas.hmac-key}") String key,
            JsonMapper json) {
        this.url = URI.create(gatewayUrl + PATH);
        this.signer = new HmacSigner(key);
        this.verifier = new HmacVerifier(signer, clock);
        this.json = json;
        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder()
                                .version(HttpClient.Version.HTTP_1_1)
                                .connectTimeout(Duration.ofSeconds(2))
                                .build());
        // Dài hơn thời gian gateway chờ bank-core (2 + 5 giây).
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    Attempt send(Inbound inbound) {
        byte[] body = json.writeValueAsBytes(inbound);
        long now = clock.instant().getEpochSecond();
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        log.info("inbound transfer sending partnerTxnId={}", inbound.partnerTxnId());
        Raw raw;
        try {
            raw =
                    client.post()
                            .uri(url)
                            .headers(headers -> {
                                if (correlationId != null) {
                                    headers.set(CorrelationIdFilter.HEADER, correlationId);
                                }
                            })
                            .header(HmacSigner.TIMESTAMP_HEADER, Long.toString(now))
                            .header(
                                    HmacSigner.SIGNATURE_HEADER,
                                    signer.signRequest("POST", url.getRawPath(), now, body))
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(body)
                            .exchange((request, response) -> {
                                try {
                                    return new Raw(
                                            response.getStatusCode().value(),
                                            response.getBody().readNBytes(MAX_REPLY_BYTES),
                                            response.getHeaders()
                                                    .getFirst(HmacSigner.TIMESTAMP_HEADER),
                                            response.getHeaders()
                                                    .getFirst(HmacSigner.SIGNATURE_HEADER));
                                } catch (IOException e) {
                                    throw new RestClientException("cannot read reply", e);
                                }
                            });
        } catch (RestClientException e) {
            return new Attempt(0, null, null, "NO_REPLY");
        }
        if (!verifier.verifyResponse(
                raw.status(), url.getRawPath(), raw.timestamp(), raw.signature(), raw.body())) {
            return new Attempt(raw.status(), null, null, "UNTRUSTED_REPLY");
        }
        try {
            Body reply = json.readValue(raw.body(), Body.class);
            return new Attempt(raw.status(), reply.result(), reply.reasonCode(), reply.code());
        } catch (JacksonException e) {
            return new Attempt(raw.status(), null, null, "UNREADABLE_REPLY");
        }
    }
}
