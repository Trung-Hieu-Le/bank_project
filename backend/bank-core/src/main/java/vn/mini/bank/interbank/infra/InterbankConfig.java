package vn.mini.bank.interbank.infra;

import java.time.Clock;
import java.time.Duration;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.config.TopicBuilder;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.interbank.InterbankCommand;
import vn.mini.bank.interbank.domain.BeneficiaryDirectory;
import vn.mini.bank.interbank.domain.InquiryRateLimiter;
import vn.mini.bank.interbank.domain.PartnerStatement;

@Configuration
@InterbankEnabled
@EnableConfigurationProperties(InterbankProperties.class)
class InterbankConfig {

    private static final String RESULT_TOPIC = "bank.interbank.result";

    @Bean
    BeneficiaryDirectory beneficiaryDirectory(
            InterbankProperties p, Clock clock, InterbankMetrics metrics) {
        return new GatewayBeneficiaryDirectory(
                new GatewayClient(
                        p.gatewayUrl(),
                        p.internalHmacKey(),
                        clock,
                        Duration.ofSeconds(6),
                        metrics));
    }

    @Bean
    PartnerStatement partnerStatement(
            InterbankProperties p, Clock clock, InterbankMetrics metrics, JsonMapper json) {
        // Dài hơn ba lần thử của gateway với đối tác (3 x 7 giây).
        return new GatewayPartnerStatement(
                new GatewayClient(
                        p.gatewayUrl(),
                        p.internalHmacKey(),
                        clock,
                        Duration.ofSeconds(25),
                        metrics),
                json);
    }

    @Bean
    InquiryRateLimiter inquiryRateLimiter(
            StringRedisTemplate redis, InterbankProperties p, Clock clock) {
        return new RedisInquiryRateLimiter(redis, p.inquiryRateLimitPerMinute(), clock);
    }

    @Bean
    NewTopic interbankResultTopic(@Value("${transfer.events.topic-partitions}") int partitions) {
        return TopicBuilder.name(RESULT_TOPIC).partitions(partitions).replicas(1).build();
    }

    @Bean
    NewTopic interbankResultDeadLetterTopic(
            @Value("${transfer.events.topic-partitions}") int partitions) {
        return TopicBuilder.name(RESULT_TOPIC + ".DLT").partitions(partitions).replicas(1).build();
    }

    /** Broker không tự tạo topic (compose), nên ứng dụng tạo. */
    @Bean
    NewTopic interbankCommandTopic(@Value("${transfer.events.topic-partitions}") int partitions) {
        return TopicBuilder.name(InterbankCommand.TOPIC).partitions(partitions).replicas(1).build();
    }
}
