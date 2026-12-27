package vn.mini.bank.iam.infra;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import vn.mini.bank.audit.AuditWriter;
import vn.mini.bank.iam.application.SecurityEvent;
import vn.mini.bank.iam.application.SecurityEventPublisher;
import vn.mini.bank.iam.domain.IamErrorCode;

/**
 * Spring Security cho {@code iam} (DD §9.1): mặc định từ chối ({@code
 * anyRequest().authenticated()}), chỉ HS256 qua {@link JwtValidation}, stateless, không CSRF (API
 * chỉ dùng Bearer, không cookie), 401/403 dạng {@code ErrorResponse}. Quyền theo vai trò khai báo
 * bằng {@code @PreAuthorize} ở từng endpoint (test {@code EveryEndpointDeclaresAccessTest} bắt
 * endpoint thiếu).
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
class SecurityConfig {

    private static final String[] PUBLIC_POST = {
        "/auth/register", "/auth/login", "/auth/refresh", "/auth/logout"
    };

    @Bean
    JwtDecoder jwtDecoder(JwtProperties jwt) {
        return JwtValidation.decoder(jwt.secretKey(), jwt.issuer(), jwt.audience());
    }

    /**
     * {@code /internal/**}: chỉ gateway, xác thực bằng HMAC thay cho JWT (DD interbank §9). Chỉ tạo
     * khi interbank bật; tắt thì đường này rơi vào chuỗi JWT bên dưới và không có controller.
     */
    @Bean
    @Order(1)
    @ConditionalOnExpression(
            "${interbank.enabled:false} and ${transfer.events.kafka-enabled:false}")
    SecurityFilterChain internalFilterChain(
            HttpSecurity http,
            @Value("${interbank.internal-hmac-key}") String key,
            Clock clock,
            AuditWriter audit,
            MeterRegistry metrics)
            throws Exception {
        http.securityMatcher("/internal/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(
                        new GatewaySignatureFilter(key, clock, audit, metrics),
                        AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a.anyRequest().hasRole("GATEWAY"));
        return http.build();
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http, SecurityErrorWriter errors, SecurityEventPublisher events)
            throws Exception {
        var gac = new JwtGrantedAuthoritiesConverter();
        gac.setAuthoritiesClaimName("role");
        gac.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(gac);

        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a ->
                        a.requestMatchers(HttpMethod.POST, PUBLIC_POST)
                                .permitAll()
                                // WebSocket xác thực bằng tin đầu tiên (ADR-0020).
                                .requestMatchers(HttpMethod.GET, "/ws")
                                .permitAll()
                                .requestMatchers(HttpMethod.GET, "/actuator/health")
                                .permitAll()
                                // Metric mặc định không phơi ra; bật thì chỉ ADMIN đọc được.
                                .requestMatchers("/actuator/metrics", "/actuator/metrics/**")
                                .hasRole("ADMIN")
                                .anyRequest()
                                .authenticated())
                .oauth2ResourceServer(o ->
                        o.jwt(j -> j.jwtAuthenticationConverter(converter))
                                .authenticationEntryPoint((req, res, ex) -> {
                                    TokenInvalidReason.of(ex)
                                            .ifPresent(reason ->
                                                    events.publish(
                                                            SecurityEvent.tokenInvalid(reason)));
                                    errors.write(
                                            res,
                                            401,
                                            IamErrorCode.UNAUTHENTICATED,
                                            "Chưa xác thực hoặc phiên không hợp lệ",
                                            "Bearer");
                                })
                                .accessDeniedHandler((req, res, ex) -> {
                                    var caller = req.getUserPrincipal();
                                    events.publish(
                                            SecurityEvent.accessDenied(
                                                    caller == null
                                                            ? null
                                                            : UUID.fromString(caller.getName()),
                                                    req.getRequestURI()));
                                    errors.write(
                                            res,
                                            403,
                                            IamErrorCode.FORBIDDEN,
                                            "Không đủ quyền",
                                            null);
                                }));
        return http.build();
    }

    /** Sau CorrelationIdFilter (để 413 có correlationId), trước chuỗi filter bảo mật. */
    @Bean
    FilterRegistrationBean<BodySizeLimitFilter> bodySizeLimitFilter(
            SecurityErrorWriter errors, @Value("${iam.max-request-body-bytes:4096}") int max) {
        var reg = new FilterRegistrationBean<>(new BodySizeLimitFilter(max, errors));
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return reg;
    }
}
