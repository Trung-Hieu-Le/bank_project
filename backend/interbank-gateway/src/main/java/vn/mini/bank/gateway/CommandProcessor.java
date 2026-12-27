package vn.mini.bank.gateway;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.gateway.SignedClient.Reply;

/**
 * Xử lý một lệnh từ bank-core. Không giữ trạng thái tiền: chỉ trả kết quả khi đối tác trả 200, chữ
 * ký đúng, {@code ref} khớp và kết quả là {@code SUCCESS}/{@code REJECTED}. Mọi trường hợp khác
 * không phát gì, lệnh giữ {@code PENDING} (timeout không phải thất bại).
 */
class CommandProcessor {

    record Command(UUID ref, String type, String correlationId) {}

    record Order(
            UUID ref,
            String status,
            String bankCode,
            String accountNumber,
            String amount,
            String note) {}

    record Result(
            UUID ref,
            String outcome,
            String partnerTxnId,
            String reasonCode,
            String correlationId) {}

    private record Outgoing(
            UUID ref, String bankCode, String accountNumber, String amount, String note) {}

    private record PartnerReply(
            String ref, String result, String reasonCode, String partnerTxnId) {}

    /** bank-core đang ngừng hoặc không tới được: Kafka giao lại đến khi được. */
    static final class BankUnavailableException extends RuntimeException {
        BankUnavailableException(Throwable cause) {
            super("bank-core unavailable", cause);
        }
    }

    /**
     * bank-core trả lời nhưng không dùng được cho lệnh này (chữ ký sai, mã lạ, 500): thử có hạn rồi
     * vào {@code .DLT} để không chặn partition; job truy vấn của bank-core sẽ gửi lại. Cố ý không
     * cùng cây kế thừa với {@link BankUnavailableException}: error handler chỉ đổi back-off khi lớp
     * lỗi đổi.
     */
    static final class BankReplyException extends RuntimeException {
        BankReplyException(Throwable cause) {
            super("unusable bank-core reply", cause);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(CommandProcessor.class);

    private final SignedClient bank;
    private final PartnerClient partner;
    private final JsonMapper json;

    CommandProcessor(SignedClient bank, PartnerClient partner, JsonMapper json) {
        this.bank = bank;
        this.partner = partner;
        this.json = json;
    }

    Optional<Result> process(Command command) {
        if (command.ref() == null
                || !("SEND".equals(command.type()) || "INQUIRE".equals(command.type()))) {
            throw new IllegalArgumentException("malformed interbank command");
        }
        var order = fetch(command.ref());
        if (order.isEmpty() || !"PENDING".equals(order.get().status())) {
            return Optional.empty();
        }
        try {
            return ask(command, order.get());
        } catch (SignedClient.UnavailableException | CallNotPermittedException e) {
            log.warn("partner unavailable ref={} reason={}", command.ref(), e.getMessage());
        } catch (SignedClient.UntrustedReplyException e) {
            log.warn("security_event=SIGNATURE_INVALID source=partner ref={}", command.ref());
        }
        return Optional.empty();
    }

    private Optional<Order> fetch(UUID ref) {
        Reply reply;
        try {
            reply =
                    bank.exchange(
                            HttpMethod.GET, "/internal/interbank/transfers/" + ref, new byte[0]);
        } catch (SignedClient.UnavailableException e) {
            throw e.outage() ? new BankUnavailableException(e) : new BankReplyException(e);
        } catch (SignedClient.UntrustedReplyException e) {
            log.warn("security_event=SIGNATURE_INVALID source=bank ref={} {}", ref, e.getMessage());
            throw new BankReplyException(e);
        }
        if (reply.status() == 404) {
            log.warn("unknown order ref={}", ref);
            return Optional.empty();
        }
        if (reply.status() != 200) {
            throw new BankReplyException(new IllegalStateException("status " + reply.status()));
        }
        return Optional.of(json.readValue(reply.body(), Order.class));
    }

    private Optional<Result> ask(Command command, Order order) {
        Reply reply;
        if ("INQUIRE".equals(command.type())) {
            reply = partner.exchange(HttpMethod.GET, "/transfers/" + order.ref(), new byte[0]);
            // 404 có chữ ký: đối tác chưa từng nhận mã này, gửi lại cùng ref.
            if (reply.status() == 404) {
                reply = send(order);
            }
        } else {
            reply = send(order);
        }
        if (reply.status() != 200) {
            log.warn("partner status={} ref={}", reply.status(), order.ref());
            return Optional.empty();
        }
        var answer = json.readValue(reply.body(), PartnerReply.class);
        boolean terminal = "SUCCESS".equals(answer.result()) || "REJECTED".equals(answer.result());
        if (!terminal || !order.ref().toString().equals(answer.ref())) {
            return Optional.empty();
        }
        return Optional.of(
                new Result(
                        order.ref(),
                        answer.result(),
                        answer.partnerTxnId(),
                        answer.reasonCode(),
                        command.correlationId()));
    }

    private Reply send(Order order) {
        var body =
                json.writeValueAsBytes(
                        new Outgoing(
                                order.ref(),
                                order.bankCode(),
                                order.accountNumber(),
                                order.amount(),
                                order.note()));
        return partner.exchange(HttpMethod.POST, "/transfers", body);
    }
}
