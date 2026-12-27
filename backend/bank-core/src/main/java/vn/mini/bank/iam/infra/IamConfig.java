package vn.mini.bank.iam.infra;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import vn.mini.bank.common.web.CorrelationIdFilter;

/** Cấu hình hạ tầng của {@code iam}. */
@Configuration
@EnableConfigurationProperties({JwtProperties.class, LoginProperties.class})
class IamConfig {

    /** bcrypt (ADR-0006). Cost 4–31; mặc định 10, chỉnh theo số đo ở P15. */
    @Bean
    PasswordEncoder passwordEncoder(@Value("${iam.bcrypt-cost:10}") int cost) {
        if (cost < 4 || cost > 31) {
            throw new IllegalStateException("BCRYPT_COST phải trong khoảng 4..31");
        }
        return new BCryptPasswordEncoder(cost);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Chạy đầu tiên để mọi log/lỗi/audit sau đó có correlationId. */
    @Bean
    FilterRegistrationBean<CorrelationIdFilter> correlationIdFilter() {
        var reg = new FilterRegistrationBean<>(new CorrelationIdFilter());
        reg.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return reg;
    }

    @Bean
    vn.mini.bank.iam.application.SeedAdminInitializer seedAdminInitializer(
            vn.mini.bank.iam.domain.UserRepository users,
            PasswordEncoder encoder,
            Clock clock,
            @Value("${iam.admin-seed.phone:}") String phone,
            @Value("${iam.admin-seed.password:}") String password,
            org.springframework.transaction.support.TransactionTemplate tx,
            vn.mini.bank.iam.application.SecurityEventPublisher events) {
        return new vn.mini.bank.iam.application.SeedAdminInitializer(
                users, encoder, clock, phone, password, tx, events);
    }

    @Bean
    JwtTokenIssuer jwtTokenIssuer(JwtProperties jwt, Clock clock) {
        return new JwtTokenIssuer(
                jwt.secretKey(), clock, jwt.issuer(), jwt.audience(), jwt.accessTtl());
    }

    @Bean
    vn.mini.bank.iam.application.AuthSettings authSettings(
            JwtProperties jwt, LoginProperties login) {
        return new vn.mini.bank.iam.application.AuthSettings(
                login.maxFails(), login.lock(), jwt.accessTtl(), jwt.refreshTtl());
    }
}
