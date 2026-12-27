package vn.mini.bank.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.notification.application.NotificationRecorder;
import vn.mini.bank.support.AbstractContainerTest;
import vn.mini.bank.support.TestTokens;
import vn.mini.bank.transfer.TransferCompleted;
import vn.mini.bank.transfer.TransferFixtures;
import vn.mini.bank.transfer.application.OpeningBalanceSeeder;

/** realtime FR-01, NFR-01: kết nối thật qua Tomcat và Redis. */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"iam.bcrypt-cost=4", "realtime.auth-timeout=1s"})
@ActiveProfiles("test")
class RealtimeSocketTest extends AbstractContainerTest {

    @LocalServerPort int port;
    @Autowired Realtime realtime;
    @Autowired NotificationRecorder recorder;
    @Autowired OpeningBalanceSeeder seeder;
    @Autowired JdbcClient jdbc;

    /** Tin nhận được; khi đóng thì thêm {@code "closed <code>"}. */
    private static final class Client implements WebSocket.Listener {
        final LinkedBlockingQueue<String> events = new LinkedBlockingQueue<>();
        WebSocket socket;

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            events.add(data.toString());
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            events.add("closed " + code);
            return null;
        }

        String next() throws InterruptedException {
            return events.poll(5, TimeUnit.SECONDS);
        }

        String nextOrNothing() throws InterruptedException {
            return events.poll(500, TimeUnit.MILLISECONDS);
        }
    }

    private Client connect(String origin) {
        return connect(origin, null);
    }

    private Client connect(String origin, String forwardedFor) {
        var client = new Client();
        var builder = HttpClient.newHttpClient().newWebSocketBuilder();
        if (forwardedFor != null) {
            builder.header("X-Forwarded-For", forwardedFor);
        }
        if (origin != null) {
            builder.header("Origin", origin);
        }
        client.socket =
                builder.buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), client).join();
        return client;
    }

    private Client login(UUID user) throws InterruptedException {
        var client = connect(null);
        authenticate(client, TestTokens.bearer(user, "CUSTOMER").substring("Bearer ".length()));
        assertThat(client.next()).contains("ready");
        return client;
    }

    private static void authenticate(Client client, String token) {
        client.socket.sendText("{\"type\":\"auth\",\"token\":\"" + token + "\"}", true).join();
    }

    @Test
    void signalReachesOnlyItsOwner() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        Client first = login(a);
        Client second = login(b);

        realtime.notificationsChanged(a);

        assertThat(first.next()).isEqualTo("{\"type\":\"notification\"}");
        assertThat(second.nextOrNothing()).isNull();
        UUID ref = UUID.randomUUID();
        realtime.interbankChanged(b, ref);
        assertThat(second.next()).contains("interbank", ref.toString());
    }

    @Test
    void recordedTransferSignalsBothSidesAfterCommit() throws Exception {
        var fx = new TransferFixtures(jdbc, seeder);
        UUID payer = fx.user();
        UUID payee = fx.user();
        var from = fx.account(payer, 100_000);
        var to = fx.account(payee, 0);
        Client sender = login(payer);
        Client receiver = login(payee);
        UUID transferId = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO transfer (id, initiator_user_id, source_account_id,"
                                + " destination_account_id, destination_number, amount, status,"
                                + " completed_at) SELECT ?, ?, ?, id, account_number, 10,"
                                + " 'COMPLETED', now() FROM account WHERE id = ?")
                .params(transferId, payer, from.id(), to.id())
                .update();

        recorder.record(
                TransferCompleted.of(
                        transferId,
                        from.id(),
                        to.id(),
                        Money.vnd(10),
                        Instant.now(),
                        null,
                        null,
                        null));

        assertThat(sender.next()).contains("notification");
        assertThat(receiver.next()).contains("notification");
    }

    @Test
    void badTokenOrSilenceIsClosed() throws Exception {
        Client forged = connect(null);
        authenticate(forged, "not-a-token");
        assertThat(forged.next()).isEqualTo("closed 4001");

        Client silent = connect(null);
        assertThat(silent.next()).isEqualTo("closed 4001");
    }

    @Test
    void sixthConnectionAndRevokedUserAreClosed() throws Exception {
        UUID user = UUID.randomUUID();
        var open = new java.util.ArrayList<Client>();
        for (int i = 0; i < 5; i++) {
            open.add(login(user));
        }
        Client extra = connect(null);
        authenticate(extra, TestTokens.bearer(user, "CUSTOMER").substring("Bearer ".length()));
        assertThat(extra.next()).isEqualTo("closed 4008");

        realtime.disconnect(user);

        for (Client client : open) {
            assertThat(client.next()).isEqualTo("closed 4001");
        }
    }

    @Test
    void onePeerCannotHoldMoreThanItsShareOfPendingConnections() throws Exception {
        var silent = new java.util.ArrayList<Client>();
        for (int i = 0; i < 10; i++) {
            // Không bật forward-headers-strategy: X-Forwarded-For tự khai không được tin.
            silent.add(connect(null, "203.0.113." + i));
        }

        assertThat(connect(null, "203.0.113.99").next()).isEqualTo("closed 1013");

        for (Client client : silent) {
            assertThat(client.next()).isEqualTo("closed 4001");
        }
        login(UUID.randomUUID()); // chỗ đã được trả
    }

    @Test
    void foreignOriginIsRefused() {
        assertThatThrownBy(() -> connect("http://evil.example"))
                .hasMessageContaining("WebSocketHandshakeException");
    }
}
