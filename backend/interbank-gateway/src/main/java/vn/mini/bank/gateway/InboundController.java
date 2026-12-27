package vn.mini.bank.gateway;

import java.util.Objects;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.error.ErrorResponse;

/**
 * EXT-02: đối tác gọi lệnh đến. Chữ ký đối tác được kiểm (và response được ký) ở filter; ở đây chỉ
 * chuyển tiếp cho bank-core bằng khóa nội bộ. Không retry: bank-core không trả lời chắc chắn thì
 * báo 503, đối tác gửi lại cùng mã giao dịch và bank-core khử trùng.
 */
@RestController
class InboundController {

    /** Chỉ các trường này được chuyển tiếp; bank-core kiểm định dạng. */
    record Inbound(
            String bankCode,
            String partnerTxnId,
            String accountNumber,
            String amount,
            String note,
            String senderName) {

        boolean hasLoneSurrogate() {
            return Stream.of(bankCode, partnerTxnId, accountNumber, amount, note, senderName)
                    .filter(Objects::nonNull)
                    .anyMatch(value ->
                            value.codePoints()
                                    .anyMatch(c -> Character.getType(c) == Character.SURROGATE));
        }

        @Override
        public String toString() {
            return "Inbound[redacted]";
        }
    }

    record Decision(String result, String reasonCode) {}

    private static final Logger log = LoggerFactory.getLogger(InboundController.class);

    private final SignedClient bank;
    private final JsonMapper json;

    InboundController(GatewayProperties properties, JsonMapper json) {
        this.bank = new SignedClient(properties.bankUrl(), properties.internalHmacKey());
        this.json = json;
    }

    @PostMapping("/partner/inbound")
    ResponseEntity<?> inbound(@RequestBody byte[] raw) {
        Inbound body;
        try {
            body = json.readValue(raw, Inbound.class);
        } catch (JacksonException e) {
            return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        }
        // Surrogate lẻ không mã hóa được UTF-8: chuyển tiếp sẽ lỗi mãi và đối tác gửi lại mãi.
        if (body == null || body.hasLoneSurrogate()) {
            return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        }
        try {
            var reply =
                    bank.exchange(
                            HttpMethod.POST,
                            "/internal/interbank/inbound",
                            json.writeValueAsBytes(body));
            log.info("inbound forwarded status={}", reply.status());
            return switch (reply.status()) {
                case 200 -> ResponseEntity.ok(json.readValue(reply.body(), Decision.class));
                case 400 -> error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
                case 409 -> error(HttpStatus.CONFLICT, "REF_CONFLICT");
                default -> unavailable("status " + reply.status());
            };
        } catch (SignedClient.UntrustedReplyException e) {
            log.warn("security_event=SIGNATURE_INVALID source=bank call=inbound");
            return unavailable("untrusted reply");
        } catch (SignedClient.UnavailableException | JacksonException e) {
            return unavailable(e.getClass().getSimpleName());
        }
    }

    private static ResponseEntity<?> unavailable(String reason) {
        log.warn("inbound not forwarded: {}", reason);
        return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
    }

    private static ResponseEntity<?> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).body(ErrorResponse.of(code, status.getReasonPhrase()));
    }
}
