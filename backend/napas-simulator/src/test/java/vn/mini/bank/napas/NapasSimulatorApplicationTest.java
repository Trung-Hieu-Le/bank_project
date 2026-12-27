package vn.mini.bank.napas;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.client.RestClient;

/** Khung service khởi động được và chỉ mở actuator health. */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "napas.hmac-key=" + NapasSimulatorApplicationTest.KEY)
class NapasSimulatorApplicationTest {

    static final String KEY = "test-only-key-0123456789-abcdefghij";

    @LocalServerPort int port;

    @Test
    void healthIsUp() {
        assertThat(status("/actuator/health")).isEqualTo(200);
    }

    @Test
    void otherActuatorEndpointsAreNotExposed() {
        long now = java.time.Instant.now().getEpochSecond();
        var signer = new vn.mini.bank.common.signature.HmacSigner(KEY);
        String signature = signer.signRequest("GET", "/actuator/env", now, new byte[0]);
        int signed =
                RestClient.create("http://127.0.0.1:" + port)
                        .get()
                        .uri("/actuator/env")
                        .header("X-Timestamp", Long.toString(now))
                        .header("X-Signature", signature)
                        .exchange((request, response) -> response.getStatusCode().value());

        // Có chữ ký hợp lệ vẫn không thấy gì; không ký thì bị chặn trước.
        assertThat(signed).isEqualTo(404);
        assertThat(status("/actuator/env")).isEqualTo(401);
    }

    private int status(String path) {
        return RestClient.create("http://127.0.0.1:" + port)
                .get()
                .uri(path)
                .exchange((request, response) -> response.getStatusCode().value());
    }
}
