package vn.mini.bank.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.util.backoff.BackOffExecution;

/** R9: chỉ sự cố hạ tầng được thử lại mãi. */
class FailureClassificationTest {

    private static final String KEY = "test-only-key-0123456789-abcdefghij";

    @ParameterizedTest
    @CsvSource({"500,false", "501,false", "502,true", "503,true", "504,true", "505,false"})
    void onlyGatewayStyleStatusesCountAsOutage(int status, boolean outage) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    exchange.sendResponseHeaders(status, -1);
                    exchange.close();
                });
        server.start();
        try {
            var client = new SignedClient("http://127.0.0.1:" + server.getAddress().getPort(), KEY);

            assertThat(failure(client).outage()).isEqualTo(outage);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aRefusedConnectionIsAnOutage() {
        assertThat(failure(new SignedClient("http://127.0.0.1:1", KEY)).outage()).isTrue();
    }

    @Test
    void anOutageBacksOffForeverAndOtherFailuresKeepTheCappedDefault() {
        var outage =
                GatewayConfig.backOffFor(
                        new CommandProcessor.BankUnavailableException(new IllegalStateException()));
        BackOffExecution execution = outage.start();
        long last = 0;
        for (int i = 0; i < 1_000; i++) {
            last = execution.nextBackOff();
            assertThat(last).isNotEqualTo(BackOffExecution.STOP);
        }
        assertThat(last).isEqualTo(30_000);

        assertThat(
                        GatewayConfig.backOffFor(
                                new CommandProcessor.BankReplyException(
                                        new IllegalStateException())))
                .isNull();
    }

    private static SignedClient.UnavailableException failure(SignedClient client) {
        try {
            client.exchange(HttpMethod.GET, "/x", new byte[0]);
        } catch (SignedClient.UnavailableException e) {
            return e;
        }
        throw new AssertionError("expected UnavailableException");
    }
}
