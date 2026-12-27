package vn.mini.bank.realtime.infra;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mini.bank.realtime.Realtime;

/**
 * Phát tín hiệu qua Redis pub/sub để mọi bản {@code bank-core} đẩy cho kết nối của mình (NFR-03).
 * Pub/sub không lưu tin: mất tín hiệu thì client đọc lại khi nối lại hoặc đổi trang.
 */
@Component
class RedisRealtime implements Realtime, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RedisRealtime.class);
    static final String CHANNEL = "realtime:signal";
    private static final long RETRY_SECONDS = 5;

    private final StringRedisTemplate redis;
    private final RealtimeHub hub;
    private final RedisMessageListenerContainer container = new RedisMessageListenerContainer();
    private final ScheduledExecutorService retry =
            Executors.newSingleThreadScheduledExecutor(r -> {
                var thread = new Thread(r, "realtime-subscribe");
                thread.setDaemon(true);
                return thread;
            });

    RedisRealtime(StringRedisTemplate redis, RedisConnectionFactory factory, RealtimeHub hub) {
        this.redis = redis;
        this.hub = hub;
        container.setConnectionFactory(factory);
        container.addMessageListener(
                (message, pattern) -> receive(new String(message.getBody())),
                new ChannelTopic(CHANNEL));
        container.afterPropertiesSet();
    }

    /**
     * Redis chưa sẵn sàng không được làm ứng dụng không khởi động (NFR-02). Container không tự đăng
     * ký lại khi lần đầu thất bại, nên phải thử tiếp ở đây; đã đăng ký được thì việc nối lại sau đó
     * do container và client Redis lo.
     */
    @EventListener(ApplicationReadyEvent.class)
    synchronized void subscribe() {
        if (retry.isShutdown()) {
            return;
        }
        try {
            container.stop(); // bỏ trạng thái dở của lần thử trước
            container.start();
        } catch (RuntimeException e) {
            log.error("realtime subscribe failed: {}", e.getClass().getSimpleName());
            retry.schedule(this::subscribe, RETRY_SECONDS, TimeUnit.SECONDS);
        }
    }

    @Override
    public void notificationsChanged(UUID userId) {
        publish("NOTIFICATION " + userId);
    }

    @Override
    public void interbankChanged(UUID userId, UUID ref) {
        publish("INTERBANK " + userId + " " + ref);
    }

    @Override
    public void disconnect(UUID userId) {
        publish("DISCONNECT " + userId);
    }

    private void publish(String signal) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            send(signal);
                        }
                    });
        } else {
            send(signal);
        }
    }

    private void send(String signal) {
        try {
            redis.convertAndSend(CHANNEL, signal);
        } catch (RuntimeException e) {
            log.warn("realtime publish failed: {}", e.getClass().getSimpleName());
        }
    }

    private void receive(String signal) {
        String[] parts = signal.split(" ");
        UUID userId = UUID.fromString(parts[1]);
        switch (parts[0]) {
            case "NOTIFICATION" -> hub.send(userId, "{\"type\":\"notification\"}");
            case "INTERBANK" ->
                    hub.send(
                            userId,
                            "{\"type\":\"interbank\",\"ref\":\""
                                    + UUID.fromString(parts[2])
                                    + "\"}");
            case "DISCONNECT" -> hub.closeUser(userId);
            default -> log.warn("unknown realtime signal");
        }
    }

    @Override
    public void destroy() throws Exception {
        retry.shutdownNow();
        synchronized (this) {
            container.destroy();
        }
    }
}
