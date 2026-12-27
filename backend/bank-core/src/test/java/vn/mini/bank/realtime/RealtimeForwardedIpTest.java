package vn.mini.bank.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import vn.mini.bank.support.AbstractContainerTest;

/** Sau reverse proxy ({@code forward-headers-strategy=native}) trần chờ tính theo IP client. */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "iam.bcrypt-cost=4",
            "server.forward-headers-strategy=native",
            "realtime.auth-timeout=3s",
            "realtime.max-pending-per-ip=2"
        })
@ActiveProfiles("test")
class RealtimeForwardedIpTest extends AbstractContainerTest {

    @LocalServerPort int port;

    private LinkedBlockingQueue<Integer> connect(String forwardedFor) {
        var closed = new LinkedBlockingQueue<Integer>();
        HttpClient.newHttpClient()
                .newWebSocketBuilder()
                .header("X-Forwarded-For", forwardedFor)
                .buildAsync(
                        URI.create("ws://127.0.0.1:" + port + "/ws"),
                        new WebSocket.Listener() {
                            @Override
                            public CompletionStage<?> onClose(WebSocket ws, int code, String why) {
                                closed.add(code);
                                return null;
                            }
                        })
                .join();
        return closed;
    }

    @Test
    void theCapAppliesPerForwardedClientAddress() throws Exception {
        connect("203.0.113.1");
        connect("203.0.113.1");

        var third = connect("203.0.113.1");
        var other = connect("203.0.113.2");

        assertThat(third.poll(2, TimeUnit.SECONDS)).isEqualTo(1013);
        assertThat(other.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }
}
