package vn.mini.bank.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("interbank")
record GatewayProperties(
        String partnerUrl,
        String bankUrl,
        String partnerHmacKey,
        String internalHmacKey,
        int topicPartitions) {

    @Override
    public String toString() {
        return "GatewayProperties[redacted]";
    }
}
