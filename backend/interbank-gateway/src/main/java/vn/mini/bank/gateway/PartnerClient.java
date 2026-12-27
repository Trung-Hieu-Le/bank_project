package vn.mini.bank.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.http.HttpMethod;
import vn.mini.bank.gateway.SignedClient.Reply;

/**
 * Gọi đối tác (DD §6.4): tổng cộng 3 lần cho lỗi tạm thời; mạch mở khi ≥ 50% trong 20 lần gọi lỗi,
 * chờ 30 giây. Mạch mở thì ném {@code CallNotPermittedException} và không thử lại. Gửi lại {@code
 * POST /transfers} an toàn vì đối tác khử trùng theo {@code ref}.
 */
class PartnerClient {

    private final SignedClient http;
    private final Retry retry;
    private final CircuitBreaker breaker;

    PartnerClient(SignedClient http) {
        this.http = http;
        this.retry =
                Retry.of(
                        "partner",
                        RetryConfig.custom()
                                .maxAttempts(3)
                                .waitDuration(Duration.ofMillis(200))
                                .retryExceptions(SignedClient.UnavailableException.class)
                                .build());
        this.breaker =
                CircuitBreaker.of(
                        "partner",
                        CircuitBreakerConfig.custom()
                                .slidingWindowSize(20)
                                .minimumNumberOfCalls(20)
                                .failureRateThreshold(50)
                                .waitDurationInOpenState(Duration.ofSeconds(30))
                                .build());
    }

    Reply exchange(HttpMethod method, String path, byte[] body) {
        return call(() -> http.exchange(method, path, body));
    }

    /** Sao kê một ngày dài hơn các phản hồi khác. */
    Reply statement(String path, int maxReplyBytes) {
        return call(() -> http.exchange(HttpMethod.GET, path, new byte[0], maxReplyBytes));
    }

    private Reply call(Supplier<Reply> request) {
        Supplier<Reply> guarded = CircuitBreaker.decorateSupplier(breaker, request);
        return Retry.decorateSupplier(retry, guarded).get();
    }
}
