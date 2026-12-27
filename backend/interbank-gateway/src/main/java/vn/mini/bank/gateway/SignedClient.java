package vn.mini.bank.gateway;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import vn.mini.bank.common.signature.HmacSigner;
import vn.mini.bank.common.signature.HmacVerifier;
import vn.mini.bank.common.web.CorrelationIdFilter;

/**
 * Gọi HTTP có ký, chỉ trả response khi chữ ký đúng (DD §2). Lỗi kết nối, timeout và 5xx là {@link
 * UnavailableException} (được thử lại); response sai chữ ký là {@link UntrustedReplyException}.
 */
class SignedClient {

    static final class UnavailableException extends RuntimeException {
        private final boolean outage;

        UnavailableException(String reason, boolean outage) {
            super(reason);
            this.outage = outage;
        }

        /** Lỗi kết nối, timeout, 502/503/504: hạ tầng chưa sẵn sàng, không do nội dung lệnh. */
        boolean outage() {
            return outage;
        }
    }

    static final class UntrustedReplyException extends RuntimeException {
        UntrustedReplyException(int status) {
            super("unsigned or badly signed reply, status " + status);
        }
    }

    record Reply(int status, byte[] body) {}

    private record Raw(int status, byte[] body, String timestamp, String signature) {}

    private static final int MAX_REPLY_BYTES = 16 * 1024;

    private final RestClient client;
    private final String baseUrl;
    private final HmacSigner signer;
    private final HmacVerifier verifier;
    private final Clock clock;

    SignedClient(String baseUrl, String key) {
        this.clock = Clock.systemUTC();
        this.signer = new HmacSigner(key);
        this.verifier = new HmacVerifier(signer, clock);
        this.baseUrl = baseUrl;
        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder()
                                .version(HttpClient.Version.HTTP_1_1)
                                .connectTimeout(Duration.ofSeconds(2))
                                .build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    /** {@code body} rỗng khi GET. Đường dẫn chỉ gồm ký tự đã kiểm ở biên. */
    Reply exchange(HttpMethod method, String path, byte[] body) {
        return exchange(method, path, body, MAX_REPLY_BYTES);
    }

    /** Phản hồi dài hơn {@code maxReplyBytes} bị cắt nên sai chữ ký và bị từ chối. */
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
                    request.exchange((req, res) -> {
                        try {
                            return new Raw(
                                    res.getStatusCode().value(),
                                    res.getBody().readNBytes(maxReplyBytes),
                                    res.getHeaders().getFirst(HmacSigner.TIMESTAMP_HEADER),
                                    res.getHeaders().getFirst(HmacSigner.SIGNATURE_HEADER));
                        } catch (IOException e) {
                            throw new UnavailableException(e.getClass().getSimpleName(), true);
                        }
                    });
        } catch (ResourceAccessException e) {
            throw new UnavailableException(e.getClass().getSimpleName(), true);
        } catch (RestClientException e) {
            throw new UnavailableException(e.getClass().getSimpleName(), false);
        }
        if (raw.status() >= 500) {
            boolean outage = raw.status() >= 502 && raw.status() <= 504;
            throw new UnavailableException("status " + raw.status(), outage);
        }
        if (!verifier.verifyResponse(
                raw.status(), signedPath, raw.timestamp(), raw.signature(), raw.body())) {
            throw new UntrustedReplyException(raw.status());
        }
        return new Reply(raw.status(), raw.body());
    }
}
