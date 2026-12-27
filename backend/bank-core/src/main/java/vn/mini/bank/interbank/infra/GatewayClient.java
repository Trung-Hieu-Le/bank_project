package vn.mini.bank.interbank.infra;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;

/**
 * Gọi gateway: ký request, kiểm chữ ký response, chuyển tiếp correlationId. Không nhận được phản
 * hồi đáng tin thì ném {@code PARTNER_UNAVAILABLE} (fail-closed). Địa chỉ chỉ lấy từ cấu hình.
 */
class GatewayClient {

    record Reply(int status, byte[] body) {}

    private record Raw(int status, byte[] body, String timestamp, String signature) {}

    private static final Logger log = LoggerFactory.getLogger(GatewayClient.class);

    private final RestClient client;
    private final String baseUrl;
    private final HmacSigner signer;
    private final HmacVerifier verifier;
    private final Clock clock;
    private final InterbankMetrics metrics;

    GatewayClient(
            String baseUrl,
            String key,
            Clock clock,
            Duration readTimeout,
            InterbankMetrics metrics) {
        this.signer = new HmacSigner(key);
        this.verifier = new HmacVerifier(signer, clock);
        this.clock = clock;
        this.baseUrl = baseUrl;
        this.metrics = metrics;
        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(readTimeout);
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    /**
     * @param path đường dẫn kèm query, chỉ gồm giá trị đã kiểm định dạng
     * @param body rỗng khi GET
     * @param maxReplyBytes phản hồi dài hơn bị cắt nên sai chữ ký và bị từ chối
     */
    Reply exchange(HttpMethod method, String path, byte[] body, int maxReplyBytes) {
        URI url = URI.create(baseUrl + path);
        String signedPath =
                url.getRawQuery() == null
                        ? url.getRawPath()
                        : url.getRawPath() + "?" + url.getRawQuery();
        long now = clock.instant().getEpochSecond();
        var request =
                client.method(method)
                        .uri(url)
                        .header(HmacSigner.TIMESTAMP_HEADER, Long.toString(now))
                        .header(
                                HmacSigner.SIGNATURE_HEADER,
                                signer.signRequest(method.name(), signedPath, now, body));
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null) {
            request.header(CorrelationIdFilter.HEADER, correlationId);
        }
        if (body.length > 0) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        Raw raw;
        try {
            raw =
                    request.exchange((req, response) ->
                            new Raw(
                                    response.getStatusCode().value(),
                                    response.getBody().readNBytes(maxReplyBytes),
                                    response.getHeaders().getFirst(HmacSigner.TIMESTAMP_HEADER),
                                    response.getHeaders().getFirst(HmacSigner.SIGNATURE_HEADER)));
        } catch (RestClientException e) {
            log.warn("gateway call failed: {}", e.getClass().getSimpleName());
            throw new InterbankException(InterbankErrorCode.PARTNER_UNAVAILABLE);
        }
        if (!verifier.verifyResponse(
                raw.status(), signedPath, raw.timestamp(), raw.signature(), raw.body())) {
            log.warn("security_event=SIGNATURE_INVALID source=gateway status={}", raw.status());
            metrics.security(InterbankMetrics.SIGNATURE_INVALID);
            throw new InterbankException(InterbankErrorCode.PARTNER_UNAVAILABLE);
        }
        return new Reply(raw.status(), raw.body());
    }

    static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
