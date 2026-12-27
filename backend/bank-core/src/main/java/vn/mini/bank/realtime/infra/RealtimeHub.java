package vn.mini.bank.realtime.infra;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

/** Kết nối đang mở của bản này, theo người dùng. */
@Component
class RealtimeHub implements DisposableBean {

    static final int MAX_PER_USER = 5;
    static final CloseStatus UNAUTHORIZED = new CloseStatus(4001, "unauthorized");
    static final CloseStatus TOO_MANY = new CloseStatus(4008, "too many connections");

    private static final TextMessage HEARTBEAT = new TextMessage("{\"type\":\"ping\"}");
    private static final Logger log = LoggerFactory.getLogger(RealtimeHub.class);

    private final Map<UUID, Set<WebSocketSession>> byUser = new ConcurrentHashMap<>();
    // Ping có thể kẹt vì client chậm: tách luồng để deadline đóng kết nối không bị trễ theo.
    private final ScheduledExecutorService deadlines = executor("realtime-deadline");
    private final ScheduledExecutorService pinger = executor("realtime-ping");

    @Autowired
    RealtimeHub() {
        this(Duration.ofSeconds(30));
    }

    RealtimeHub(Duration pingEvery) {
        long millis = pingEvery.toMillis();
        pinger.scheduleAtFixedRate(this::ping, millis, millis, TimeUnit.MILLISECONDS);
    }

    private static ScheduledExecutorService executor(String name) {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            var thread = new Thread(r, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    /** {@code false} nếu người dùng đã đủ số kết nối. */
    boolean register(UUID userId, WebSocketSession session) {
        var added = new boolean[1];
        byUser.compute(
                userId,
                (id, current) -> {
                    var set =
                            current == null
                                    ? ConcurrentHashMap.<WebSocketSession>newKeySet()
                                    : current;
                    if (set.size() < MAX_PER_USER) {
                        added[0] = set.add(session);
                    }
                    return set;
                });
        return added[0];
    }

    void unregister(UUID userId, WebSocketSession session) {
        byUser.computeIfPresent(
                userId,
                (id, set) -> {
                    set.remove(session);
                    return set.isEmpty() ? null : set;
                });
    }

    ScheduledFuture<?> closeAt(WebSocketSession session, Instant when, CloseStatus status) {
        long delay = Math.max(0, Duration.between(Instant.now(), when).toMillis());
        return deadlines.schedule(() -> close(session, status), delay, TimeUnit.MILLISECONDS);
    }

    void send(UUID userId, String json) {
        for (var session : connections(userId)) {
            send(userId, session, json);
        }
    }

    void send(UUID userId, WebSocketSession session, String json) {
        deliver(userId, session, new TextMessage(json));
    }

    /** Gửi lỗi thì bỏ khỏi hub ngay, không chờ callback đóng (có thể không bao giờ đến). */
    private void deliver(UUID userId, WebSocketSession session, WebSocketMessage<?> message) {
        try {
            session.sendMessage(message);
        } catch (IOException | RuntimeException e) {
            log.debug("realtime send failed: {}", e.getClass().getSimpleName());
            unregister(userId, session);
            close(session, CloseStatus.SESSION_NOT_RELIABLE);
        }
    }

    void closeUser(UUID userId) {
        connections(userId).forEach(session -> close(session, UNAUTHORIZED));
    }

    static void close(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException | RuntimeException e) {
            log.debug("realtime close failed: {}", e.getClass().getSimpleName());
        }
    }

    private List<WebSocketSession> connections(UUID userId) {
        return List.copyOf(byUser.getOrDefault(userId, Set.of()));
    }

    /**
     * Frame ping giữ proxy; bản tin chữ để JavaScript (không thấy frame ping) biết kết nối còn
     * sống.
     */
    private void ping() {
        byUser.forEach((userId, set) ->
                set.forEach(session -> {
                    deliver(userId, session, new PingMessage());
                    if (set.contains(session)) {
                        deliver(userId, session, HEARTBEAT);
                    }
                }));
    }

    int connectionCount(UUID userId) {
        return connections(userId).size();
    }

    @Override
    public void destroy() {
        deadlines.shutdownNow();
        pinger.shutdownNow();
    }
}
