package vn.mini.bank.common.security;

import java.time.Duration;

/** Độ lệch đồng hồ được chấp nhận khi kiểm hạn access token; dùng chung cho HTTP và WebSocket. */
public final class JwtClockSkew {

    public static final Duration VALUE = Duration.ofSeconds(5);

    private JwtClockSkew() {}
}
