package vn.mini.bank.gateway;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;
import vn.mini.bank.common.error.ErrorResponse;

/** INT-03: tra tên cho bank-core. Chữ ký nội bộ được kiểm ở filter. */
@RestController
class NameInquiryController {

    record Inquiry(String bankCode, String accountNumber) {}

    private record Answer(String bankCode, String accountNumber, String accountName) {}

    private static final Logger log = LoggerFactory.getLogger(NameInquiryController.class);

    private final PartnerClient partner;
    private final JsonMapper json;

    NameInquiryController(PartnerClient partner, JsonMapper json) {
        this.partner = partner;
        this.json = json;
    }

    @PostMapping("/internal/name-inquiry")
    ResponseEntity<?> inquire(@RequestBody Inquiry body) {
        if (body.bankCode() == null
                || !body.bankCode().matches("[A-Z0-9]{3,10}")
                || body.accountNumber() == null
                || !body.accountNumber().matches("[0-9]{6,19}")) {
            return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        }
        try {
            var reply =
                    partner.exchange(
                            HttpMethod.POST, "/name-inquiry", json.writeValueAsBytes(body));
            return switch (reply.status()) {
                case 200 ->
                        ResponseEntity.ok(
                                Map.of(
                                        "accountName",
                                        json.readValue(reply.body(), Answer.class).accountName()));
                case 404 -> error(HttpStatus.NOT_FOUND, "BENEFICIARY_NOT_FOUND");
                case 422 -> error(HttpStatus.UNPROCESSABLE_CONTENT, "BANK_NOT_SUPPORTED");
                default -> error(HttpStatus.SERVICE_UNAVAILABLE, "PARTNER_UNAVAILABLE");
            };
        } catch (SignedClient.UntrustedReplyException e) {
            log.warn("security_event=SIGNATURE_INVALID source=partner call=name-inquiry");
            return error(HttpStatus.SERVICE_UNAVAILABLE, "PARTNER_UNAVAILABLE");
        } catch (SignedClient.UnavailableException | CallNotPermittedException e) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "PARTNER_UNAVAILABLE");
        }
    }

    private static ResponseEntity<?> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).body(ErrorResponse.of(code, status.getReasonPhrase()));
    }
}
