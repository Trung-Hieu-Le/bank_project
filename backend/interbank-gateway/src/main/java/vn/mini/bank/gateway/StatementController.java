package vn.mini.bank.gateway;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;

/**
 * INT-04: sao kê đối tác cho đối soát của bank-core. Chữ ký nội bộ được kiểm ở filter; nội dung đã
 * kiểm chữ ký đối tác được chuyển nguyên.
 */
@RestController
class StatementController {

    static final int MAX_BYTES = 5 * 1024 * 1024;

    private static final Logger log = LoggerFactory.getLogger(StatementController.class);

    private final PartnerClient partner;

    StatementController(PartnerClient partner) {
        this.partner = partner;
    }

    @GetMapping("/internal/statement")
    ResponseEntity<?> statement(@RequestParam String date) {
        LocalDate day;
        try {
            day = LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        }
        try {
            var reply = partner.statement("/statement?date=" + day, MAX_BYTES);
            if (reply.status() != 200) {
                return error(HttpStatus.SERVICE_UNAVAILABLE, "PARTNER_UNAVAILABLE");
            }
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(reply.body());
        } catch (SignedClient.UntrustedReplyException e) {
            log.warn("security_event=SIGNATURE_INVALID source=partner call=statement");
            return error(HttpStatus.SERVICE_UNAVAILABLE, "PARTNER_UNAVAILABLE");
        } catch (SignedClient.UnavailableException | CallNotPermittedException e) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "PARTNER_UNAVAILABLE");
        }
    }

    private static ResponseEntity<?> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).body(ErrorResponse.of(code, status.getReasonPhrase()));
    }
}
