package vn.mini.bank.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.client.RestClient;

/** Khung service khởi động được và chỉ mở actuator health. */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "interbank.partner-hmac-key=test-only-partner-key-0123456789abcdef",
            "interbank.internal-hmac-key=test-only-internal-key-0123456789abcde",
            "spring.kafka.bootstrap-servers=127.0.0.1:1",
            "spring.kafka.listener.auto-startup=false",
            "spring.kafka.admin.auto-create=false"
        })
class InterbankGatewayApplicationTest {

    @LocalServerPort int port;

    @Test
    void healthIsUp() {
        assertThat(status("/actuator/health")).isEqualTo(200);
    }

    @Test
    void otherActuatorEndpointsAreNotExposed() {
        assertThat(status("/actuator/env")).isEqualTo(404);
    }

    private int status(String path) {
        return RestClient.create("http://127.0.0.1:" + port)
                .get()
                .uri(path)
                .exchange((request, response) -> response.getStatusCode().value());
    }
}
