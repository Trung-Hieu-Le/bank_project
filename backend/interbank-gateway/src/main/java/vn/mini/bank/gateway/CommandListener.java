package vn.mini.bank.gateway;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.web.CorrelationIdFilter;

/** EVT-01 vào, EVT-02 ra. Offset chỉ commit sau khi kết quả đã vào broker (DD §6.4). */
class CommandListener {

    static final String COMMAND_TOPIC = "bank.interbank.command";
    static final String RESULT_TOPIC = "bank.interbank.result";

    private static final Logger log = LoggerFactory.getLogger(CommandListener.class);

    private final CommandProcessor processor;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    CommandListener(
            CommandProcessor processor, KafkaTemplate<String, String> kafka, JsonMapper json) {
        this.processor = processor;
        this.kafka = kafka;
        this.json = json;
    }

    @KafkaListener(topics = COMMAND_TOPIC)
    void onCommand(String payload)
            throws InterruptedException, ExecutionException, TimeoutException {
        var command = json.readValue(payload, CommandProcessor.Command.class);
        String correlationId = command.correlationId();
        if (correlationId != null && correlationId.matches("[A-Za-z0-9._-]{1,64}")) {
            MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
        }
        try {
            log.info("interbank command ref={} type={}", command.ref(), command.type());
            var result = processor.process(command);
            if (result.isPresent()) {
                kafka.send(
                                RESULT_TOPIC,
                                result.get().ref().toString(),
                                json.writeValueAsString(result.get()))
                        .get(20, TimeUnit.SECONDS);
                log.info(
                        "interbank result published ref={} outcome={}",
                        result.get().ref(),
                        result.get().outcome());
            }
        } finally {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
    }
}
