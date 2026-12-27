package vn.mini.bank.napas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import vn.mini.bank.common.web.CorrelationIdFilter;

/** Điểm vào của Napas giả lập; chỉ dùng cho dev/demo. */
@SpringBootApplication
public class NapasSimulatorApplication {

    /** correlationId của gateway (hoặc mới) vào mọi dòng log, kể cả request bị từ chối. */
    @Bean
    FilterRegistrationBean<CorrelationIdFilter> correlationIdFilter() {
        var registration = new FilterRegistrationBean<>(new CorrelationIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    public static void main(String[] args) {
        SpringApplication.run(NapasSimulatorApplication.class, args);
    }
}
