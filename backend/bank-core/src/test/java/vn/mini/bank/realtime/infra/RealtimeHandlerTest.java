package vn.mini.bank.realtime.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

/** Đua giữa xác thực và đóng, rò mục hub, hạn đóng, tách luồng ping, trần kết nối chờ. */
class RealtimeHandlerTest {

    private static final TextMessage AUTH = new TextMessage("{\"type\":\"auth\",\"token\":\"t\"}");

    private final UUID user = UUID.randomUUID();
    private final JwtDecoder decoder = mock(JwtDecoder.class);
    private RealtimeHub hub = new RealtimeHub();

    @AfterEach
    void stop() {
        hub.destroy();
    }

    private Jwt jwt(Instant expiresAt) {
        return Jwt.withTokenValue("t")
                .header("alg", "HS256")
                .subject(user.toString())
                .expiresAt(expiresAt)
                .build();
    }

    private static WebSocketSession session(String id) {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    private RealtimeSocketHandler handler(RealtimeHub target) {
        return new RealtimeSocketHandler(
                target, decoder, JsonMapper.builder().build(), Duration.ofSeconds(5), 100, 10);
    }

    @Test
    void closingWhileTheTokenIsBeingDecodedLeavesNothingInTheHub() throws Exception {
        var handler = handler(hub);
        var session = session("s1");
        handler.afterConnectionEstablished(session);
        when(decoder.decode("t"))
                .thenAnswer(call -> {
                    handler.afterConnectionClosed(session, RealtimeHub.UNAUTHORIZED);
                    return jwt(Instant.now().plusSeconds(60));
                });

        handler.handleTextMessage(session, AUTH);

        assertThat(hub.connectionCount(user)).isZero();
        verify(session, never()).sendMessage(any());
    }

    @Test
    void theConnectionIsClosedAtExpiryPlusTheDecoderSkew() throws Exception {
        var spied = mock(RealtimeHub.class);
        when(spied.register(any(), any())).thenReturn(true);
        when(spied.closeAt(any(), any(), any()))
                .thenReturn(mock(java.util.concurrent.ScheduledFuture.class));
        var handler = handler(spied);
        var session = session("s1");
        Instant expiry = Instant.now().plusSeconds(60);
        when(decoder.decode("t")).thenReturn(jwt(expiry));

        handler.afterConnectionEstablished(session);
        handler.handleTextMessage(session, AUTH);

        verify(spied).closeAt(any(), eq(expiry.plusSeconds(5)), eq(RealtimeHub.UNAUTHORIZED));
    }

    @Test
    void aFailedSendOrPingUnregistersTheSession() throws Exception {
        var broken = session("broken");
        doThrow(new IOException("gone")).when(broken).sendMessage(any());
        hub.register(user, broken);

        hub.send(user, "{}");

        assertThat(hub.connectionCount(user)).isZero();

        hub.destroy();
        hub = new RealtimeHub(Duration.ofMillis(20));
        hub.register(user, broken);

        verify(broken, timeout(2000).atLeast(2)).close(CloseStatus.SESSION_NOT_RELIABLE);
        assertThat(hub.connectionCount(user)).isZero();
    }

    @Test
    void thePingAlsoSendsATextHeartbeatTheBrowserCanSee() throws Exception {
        hub.destroy();
        hub = new RealtimeHub(Duration.ofMillis(20));
        var session = session("s1");
        hub.register(user, session);

        verify(session, timeout(2000).atLeastOnce())
                .sendMessage(new org.springframework.web.socket.TextMessage("{\"type\":\"ping\"}"));
    }

    @Test
    void aStuckPingDoesNotDelayDeadlines() throws Exception {
        hub.destroy();
        hub = new RealtimeHub(Duration.ofMillis(20));
        var stuck = session("stuck");
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(
                        call -> {
                            entered.countDown();
                            release.await();
                            return null;
                        })
                .when(stuck)
                .sendMessage(any(PingMessage.class));
        hub.register(user, stuck);
        assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();

        var other = session("other");
        hub.closeAt(other, Instant.now(), RealtimeHub.UNAUTHORIZED);

        verify(other, timeout(2000)).close(RealtimeHub.UNAUTHORIZED);
        release.countDown();
    }

    @Test
    void pendingSlotsKeepBothCapsUnderConcurrency() throws Exception {
        var slots = new PendingSlots(100, 10);
        var accepted = new AtomicInteger();
        var one = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 2000; i++) {
                String ip = "ip" + i % 20;
                pool.execute(() -> {
                    if (slots.tryAcquire(ip)) {
                        accepted.incrementAndGet();
                        if ("ip0".equals(ip)) {
                            one.incrementAndGet();
                        }
                    }
                });
            }
        }
        assertThat(accepted).hasValue(100);
        assertThat(one.get()).isLessThanOrEqualTo(10);
        assertThat(slots.tryAcquire("new")).isFalse();

        slots.release("ip0");

        assertThat(slots.tryAcquire("new")).isTrue();
    }
}
