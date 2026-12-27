package vn.mini.bank.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * Spike T1 (ADR-0018): thư viện lõi Resilience4j chạy được cùng RestClient của Boot 4.1.3. Thời
 * gian rút ngắn so với DD §6.4 để test nhanh.
 */
class ResilienceSpikeTest {

    private final AtomicInteger hits = new AtomicInteger();
    private HttpServer server;
    private RestClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        handle("/slow", 200, Duration.ofSeconds(3));
        handle("/error", 500, Duration.ZERO);
        handle("/reject", 400, Duration.ZERO);
        server.start();

        var factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        // Đủ rộng để ca không nhằm test timeout không bị hủy khi máy đang tải.
        factory.setReadTimeout(Duration.ofSeconds(1));
        client =
                RestClient.builder()
                        .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                        .requestFactory(factory)
                        .build();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readTimeoutIsRetried() {
        assertThatThrownBy(() -> Retry.decorateSupplier(retry(), call("/slow")).get())
                .isInstanceOf(ResourceAccessException.class);
        assertThat(hits).hasValue(3);
    }

    @Test
    void serverErrorIsRetried() {
        assertThatThrownBy(() -> Retry.decorateSupplier(retry(), call("/error")).get())
                .isInstanceOf(HttpServerErrorException.class);
        assertThat(hits).hasValue(3);
    }

    @Test
    void clientErrorIsNotRetried() {
        assertThatThrownBy(() -> Retry.decorateSupplier(retry(), call("/reject")).get())
                .isInstanceOf(HttpClientErrorException.class);
        assertThat(hits).hasValue(1);
    }

    @Test
    void circuitOpensAndStopsCallingPartner() {
        var breaker =
                CircuitBreaker.of(
                        "partner",
                        CircuitBreakerConfig.custom()
                                .slidingWindowSize(4)
                                .minimumNumberOfCalls(4)
                                .failureRateThreshold(50)
                                .waitDurationInOpenState(Duration.ofSeconds(30))
                                .build());
        Supplier<String> guarded = CircuitBreaker.decorateSupplier(breaker, call("/error"));
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(guarded::get).isInstanceOf(HttpServerErrorException.class);
        }

        assertThatThrownBy(guarded::get).isInstanceOf(CallNotPermittedException.class);
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(hits).hasValue(4);
    }

    private Retry retry() {
        return Retry.of(
                "partner",
                RetryConfig.custom()
                        .maxAttempts(3)
                        .waitDuration(Duration.ofMillis(10))
                        .retryExceptions(
                                ResourceAccessException.class, HttpServerErrorException.class)
                        .build());
    }

    private Supplier<String> call(String path) {
        return () -> client.get().uri(path).retrieve().body(String.class);
    }

    private void handle(String path, int status, Duration delay) {
        server.createContext(
                path,
                exchange -> {
                    hits.incrementAndGet();
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.sendResponseHeaders(status, -1);
                    exchange.close();
                });
    }
}
