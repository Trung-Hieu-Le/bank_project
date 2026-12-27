package vn.mini.bank.interbank.infra;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/** Bật khi có cả cờ chức năng và Kafka (DD §7, §8). */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ConditionalOnExpression(InterbankEnabled.EXPRESSION)
public @interface InterbankEnabled {

    String EXPRESSION = "${interbank.enabled:false} and ${transfer.events.kafka-enabled:false}";
}
