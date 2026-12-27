package vn.mini.bank.gateway;

import java.time.Clock;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.signature.SignedExchangeFilter;
import vn.mini.bank.common.web.CorrelationIdFilter;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GatewayProperties.class)
class GatewayConfig {

    @Bean
    PartnerClient partnerClient(GatewayProperties p) {
        return new PartnerClient(new SignedClient(p.partnerUrl(), p.partnerHmacKey()));
    }

    @Bean
    CommandProcessor commandProcessor(GatewayProperties p, PartnerClient partner, JsonMapper json) {
        return new CommandProcessor(
                new SignedClient(p.bankUrl(), p.internalHmacKey()), partner, json);
    }

    @Bean
    CommandListener commandListener(
            CommandProcessor processor, KafkaTemplate<String, String> kafka, JsonMapper json) {
        return new CommandListener(processor, kafka, json);
    }

    @Bean
    FilterRegistrationBean<SignedExchangeFilter> internalSignatureFilter(GatewayProperties p) {
        var registration =
                new FilterRegistrationBean<>(
                        new SignedExchangeFilter(p.internalHmacKey(), Clock.systemUTC()));
        registration.addUrlPatterns("/internal/*");
        return registration;
    }

    /** Trước các filter chữ ký, để cả dòng log từ chối cũng có correlationId. */
    @Bean
    FilterRegistrationBean<CorrelationIdFilter> correlationIdFilter() {
        var registration = new FilterRegistrationBean<>(new CorrelationIdFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    /** Đối tác gọi vào bằng khóa đối tác, không phải khóa nội bộ (DD interbank §2). */
    @Bean
    FilterRegistrationBean<SignedExchangeFilter> partnerSignatureFilter(GatewayProperties p) {
        var registration =
                new FilterRegistrationBean<>(
                        new SignedExchangeFilter(p.partnerHmacKey(), Clock.systemUTC()));
        registration.addUrlPatterns("/partner/*");
        return registration;
    }

    /**
     * Tin sai định dạng vào {@code .DLT} ngay; bank-core ngừng (kết nối, timeout, 502/503/504) thì
     * thử lại mãi, giãn tới 30 giây; lỗi khác thử lại 3 lần rồi vào {@code .DLT} (job truy vấn của
     * bank-core sẽ gửi lại).
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> template) {
        var handler =
                new DefaultErrorHandler(
                        new DeadLetterPublishingRecoverer(
                                template,
                                (rec, ex) ->
                                        new TopicPartition(rec.topic() + ".DLT", rec.partition())),
                        new FixedBackOff(1000L, 3));
        handler.addNotRetryableExceptions(
                IllegalArgumentException.class, tools.jackson.core.JacksonException.class);
        handler.setBackOffFunction((rec, ex) -> backOffFor(ex));
        return handler;
    }

    static BackOff backOffFor(Throwable failure) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof CommandProcessor.BankUnavailableException) {
                var backOff = new ExponentialBackOff(1000L, 2);
                backOff.setMaxInterval(30_000L);
                return backOff;
            }
        }
        return null;
    }

    @Bean
    NewTopic commandDeadLetterTopic(GatewayProperties p) {
        return topic(CommandListener.COMMAND_TOPIC + ".DLT", p);
    }

    @Bean
    NewTopic resultTopic(GatewayProperties p) {
        return topic(CommandListener.RESULT_TOPIC, p);
    }

    private static NewTopic topic(String name, GatewayProperties p) {
        return TopicBuilder.name(name).partitions(p.topicPartitions()).replicas(1).build();
    }
}
