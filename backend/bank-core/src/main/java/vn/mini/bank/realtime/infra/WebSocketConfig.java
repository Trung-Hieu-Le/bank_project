package vn.mini.bank.realtime.infra;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * Endpoint {@code /ws}. Không cấu hình origin thì Spring chỉ nhận cùng origin (chống trang lạ mở
 * kết nối từ trình duyệt của người dùng).
 */
@Configuration
@EnableWebSocket
class WebSocketConfig implements WebSocketConfigurer {

    private final RealtimeSocketHandler handler;
    private final String[] allowedOrigins;

    WebSocketConfig(
            RealtimeSocketHandler handler,
            @Value("${realtime.allowed-origins:}") String[] allowedOrigins) {
        this.handler = handler;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        var registration = registry.addHandler(handler, "/ws");
        if (allowedOrigins.length > 0) {
            registration.setAllowedOrigins(allowedOrigins);
        }
    }
}
