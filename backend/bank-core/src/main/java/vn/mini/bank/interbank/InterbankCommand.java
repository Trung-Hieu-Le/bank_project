package vn.mini.bank.interbank;

import java.util.UUID;
import org.springframework.modulith.events.Externalized;
import vn.mini.bank.common.web.CorrelationIdFilter;

/** EVT-01: yêu cầu gateway gửi hoặc truy vấn một lệnh. Chỉ mang mã tham chiếu. */
@Externalized(InterbankCommand.TOPIC + "::#{#this.ref().toString()}")
public record InterbankCommand(UUID ref, Type type, String correlationId) {

    public enum Type {
        SEND,
        INQUIRE
    }

    public static final String TOPIC = "bank.interbank.command";

    public static InterbankCommand send(UUID ref) {
        return new InterbankCommand(ref, Type.SEND, CorrelationIdFilter.current());
    }

    /**
     * @param correlationId của request đã gửi lệnh; {@code null} thì dùng ngữ cảnh hiện tại
     */
    public static InterbankCommand inquire(UUID ref, String correlationId) {
        return new InterbankCommand(
                ref,
                Type.INQUIRE,
                correlationId != null ? correlationId : CorrelationIdFilter.current());
    }
}
