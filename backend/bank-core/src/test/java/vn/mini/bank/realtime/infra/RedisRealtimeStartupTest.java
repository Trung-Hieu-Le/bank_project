package vn.mini.bank.realtime.infra;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.mini.bank.support.AbstractContainerTest;

/**
 * Redis chưa chạy lúc ứng dụng khởi động: đăng ký kênh phải tự thành công khi Redis lên lại. "Redis
 * tắt" là một cổng chưa ai nghe; "bật" là mở cổng đó và chuyển tiếp tới Redis thật.
 */
class RedisRealtimeStartupTest extends AbstractContainerTest {

    private final List<AutoCloseable> open = new CopyOnWriteArrayList<>();

    @Test
    void subscribesOnceRedisBecomesReachable() throws Exception {
        int port;
        try (var probe = new ServerSocket(0)) {
            port = probe.getLocalPort();
        }
        var factory =
                new LettuceConnectionFactory(
                        new RedisStandaloneConfiguration("127.0.0.1", port),
                        LettuceClientConfiguration.builder()
                                .commandTimeout(Duration.ofMillis(500))
                                .build());
        factory.afterPropertiesSet();
        factory.start();
        var direct = new LettuceConnectionFactory(redisHost(), redisPort());
        direct.afterPropertiesSet();
        direct.start();
        var hub = mock(RealtimeHub.class);
        var realtime = new RedisRealtime(new StringRedisTemplate(factory), factory, hub);
        UUID user = UUID.randomUUID();
        try {
            realtime.subscribe(); // Redis đang tắt: không được ném

            forward(port);
            var publisher = new StringRedisTemplate(direct);
            awaitSignal(publisher, hub, UUID.randomUUID());

            // Mất kết nối sau khi đã đăng ký: cũng phải tự nghe lại.
            disconnect();
            forward(port);
            awaitSignal(publisher, hub, UUID.randomUUID());
        } finally {
            realtime.destroy();
            factory.destroy();
            direct.destroy();
            disconnect();
        }
    }

    private static void awaitSignal(StringRedisTemplate publisher, RealtimeHub hub, UUID user)
            throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(30);
        while (true) {
            publisher.convertAndSend(RedisRealtime.CHANNEL, "NOTIFICATION " + user);
            Thread.sleep(200);
            try {
                verify(hub, atLeastOnce()).send(eq(user), eq("{\"type\":\"notification\"}"));
                return;
            } catch (AssertionError e) {
                if (Instant.now().isAfter(deadline)) {
                    throw e;
                }
            }
        }
    }

    private void disconnect() throws Exception {
        for (var closeable : open) {
            closeable.close();
        }
        open.clear();
    }

    private void forward(int port) throws IOException {
        var server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress("127.0.0.1", port));
        open.add(server);
        Thread.ofVirtual()
                .start(() -> {
                    try {
                        while (true) {
                            Socket in = server.accept();
                            Socket out = new Socket(redisHost(), redisPort());
                            open.add(in);
                            open.add(out);
                            pipe(in, out);
                            pipe(out, in);
                        }
                    } catch (IOException closed) {
                        // Test kết thúc.
                    }
                });
    }

    private static void pipe(Socket from, Socket to) {
        Thread.ofVirtual()
                .start(() -> {
                    try {
                        from.getInputStream().transferTo(to.getOutputStream());
                    } catch (IOException closed) {
                        // Một đầu đã đóng.
                    }
                });
    }
}
