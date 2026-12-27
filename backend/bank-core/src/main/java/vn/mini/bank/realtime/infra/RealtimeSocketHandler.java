package vn.mini.bank.realtime.infra;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.security.JwtClockSkew;

/**
 * Client gửi {@code {"type":"auth","token":"..."}} ở tin đầu tiên (không đặt token lên URL). Kết
 * nối tự đóng khi access token hết hạn; client nối lại bằng token mới.
 */
@Component
class RealtimeSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(RealtimeSocketHandler.class);
    private static final int MAX_MESSAGE_BYTES = 4096;

    private record Auth(String type, String token) {}

    private static final class State {
        final WebSocketSession session;
        final String ip;
        // Các trường dưới chỉ đọc/ghi trong synchronized(state).
        ScheduledFuture<?> deadline;
        UUID userId;
        boolean pending = true;
        boolean closed;

        State(WebSocketSession session, String ip) {
            this.session = session;
            this.ip = ip;
        }
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final RealtimeHub hub;
    private final JwtDecoder decoder;
    private final JsonMapper json;
    private final Duration authTimeout;
    private final PendingSlots slots;

    RealtimeSocketHandler(
            RealtimeHub hub,
            JwtDecoder decoder,
            JsonMapper json,
            @Value("${realtime.auth-timeout:5s}") Duration authTimeout,
            @Value("${realtime.max-pending:100}") int maxPending,
            @Value("${realtime.max-pending-per-ip:10}") int maxPendingPerIp) {
        this.hub = hub;
        this.decoder = decoder;
        this.json = json;
        this.authTimeout = authTimeout;
        this.slots = new PendingSlots(maxPending, maxPendingPerIp);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession raw) {
        raw.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
        String ip = clientIp(raw);
        if (!slots.tryAcquire(ip)) {
            RealtimeHub.close(raw, CloseStatus.SERVICE_OVERLOAD);
            return;
        }
        var state = new State(new ConcurrentWebSocketSessionDecorator(raw, 2000, 16 * 1024), ip);
        // Ghi vào map trước khi hẹn giờ: callback đóng luôn thấy phiên để trả chỗ.
        synchronized (state) {
            states.put(raw.getId(), state);
            state.deadline =
                    hub.closeAt(
                            state.session,
                            Instant.now().plus(authTimeout),
                            RealtimeHub.UNAUTHORIZED);
        }
    }

    /**
     * IP của client. Sau reverse proxy, chỉ đúng khi bật {@code server.forward-headers-strategy}
     * (Tomcat chỉ tin {@code X-Forwarded-For} từ proxy trong mạng nội bộ); header không được đọc
     * trực tiếp ở đây.
     */
    private static String clientIp(WebSocketSession session) {
        var address = session.getRemoteAddress();
        return address == null ? "unknown" : address.getHostString();
    }

    @Override
    protected void handleTextMessage(WebSocketSession raw, TextMessage message) throws IOException {
        var state = states.get(raw.getId());
        if (state == null) {
            return;
        }
        synchronized (state) {
            if (state.closed || state.userId != null) {
                return; // client không gửi gì sau khi xác thực
            }
        }
        Jwt jwt = verify(message.getPayload());
        if (jwt == null) {
            log.warn("security_event=WEBSOCKET_AUTH_FAILED");
            RealtimeHub.close(state.session, RealtimeHub.UNAUTHORIZED);
            return;
        }
        UUID userId = UUID.fromString(jwt.getSubject());
        boolean full;
        // Không làm I/O trong khối này: đóng phiên gọi ngược afterConnectionClosed trên luồng khác.
        synchronized (state) {
            // Deadline hoặc client có thể đã đóng trong lúc giải mã: đăng ký lúc này sẽ rò mục hub.
            if (state.closed || state.userId != null || !state.session.isOpen()) {
                return;
            }
            full = !hub.register(userId, state.session);
            if (!full) {
                state.userId = userId;
                release(state);
                state.deadline.cancel(false);
                // Đóng khi HTTP cũng từ chối token, để client không nối lại bằng token cũ.
                state.deadline =
                        hub.closeAt(
                                state.session,
                                jwt.getExpiresAt().plus(JwtClockSkew.VALUE),
                                RealtimeHub.UNAUTHORIZED);
            }
        }
        if (full) {
            RealtimeHub.close(state.session, RealtimeHub.TOO_MANY);
            return;
        }
        hub.send(userId, state.session, "{\"type\":\"ready\"}");
    }

    private void release(State state) {
        if (state.pending) {
            state.pending = false;
            slots.release(state.ip);
        }
    }

    private Jwt verify(String payload) {
        try {
            var auth = json.readValue(payload, Auth.class);
            return auth != null && "auth".equals(auth.type()) && auth.token() != null
                    ? decoder.decode(auth.token())
                    : null;
        } catch (JacksonException | JwtException e) {
            return null;
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession raw, CloseStatus status) {
        var state = states.remove(raw.getId());
        if (state == null) {
            return;
        }
        synchronized (state) {
            state.closed = true;
            release(state);
            state.deadline.cancel(false);
            if (state.userId != null) {
                hub.unregister(state.userId, state.session);
            }
        }
    }
}
