package vn.mini.bank.napas;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.common.logging.Masking;
import vn.mini.bank.napas.TransferStore.Entry;
import vn.mini.bank.napas.TransferStore.Order;
import vn.mini.bank.napas.TransferStore.Result;
import vn.mini.bank.napas.TransferStore.Scenario;

/** API đối tác (EXT-01). Mọi đường ở đây đều qua {@link SignatureFilter}. */
@RestController
class PartnerController {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    record NameInquiry(
            @NotNull @Pattern(regexp = "[A-Z0-9]{3,10}") String bankCode,
            @NotNull @Pattern(regexp = "[0-9]{6,19}") String accountNumber) {}

    record TransferRequest(
            @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String ref,
            @NotNull @Pattern(regexp = "[A-Z0-9]{3,10}") String bankCode,
            @NotNull @Pattern(regexp = "[0-9]{6,19}") String accountNumber,
            @NotNull @Pattern(regexp = "[1-9][0-9]{0,17}") String amount,
            @Size(max = 140) String note) {}

    record TransferResponse(String ref, Result result, String reasonCode, String partnerTxnId) {}

    record StatementItem(
            String ref,
            String direction,
            String bankCode,
            String amount,
            Result result,
            String partnerTxnId,
            Instant at) {}

    record Statement(List<StatementItem> items) {}

    private static final Logger log = LoggerFactory.getLogger(PartnerController.class);

    private final TransferStore store;
    private final Duration delay;
    private final Duration noReplyHold;

    PartnerController(
            TransferStore store,
            @Value("${napas.delay}") Duration delay,
            @Value("${napas.no-reply-hold}") Duration noReplyHold) {
        this.store = store;
        this.delay = delay;
        this.noReplyHold = noReplyHold;
    }

    @GetMapping("/banks")
    List<PartnerData.Bank> banks() {
        return PartnerData.BANKS;
    }

    @PostMapping("/name-inquiry")
    ResponseEntity<?> nameInquiry(@Valid @RequestBody NameInquiry body) {
        if (!PartnerData.supports(body.bankCode())) {
            return error(HttpStatus.UNPROCESSABLE_CONTENT, "BANK_NOT_SUPPORTED");
        }
        return PartnerData.accountName(body.accountNumber())
                .<ResponseEntity<?>>map(name ->
                        ResponseEntity.ok(
                                Map.of(
                                        "bankCode", body.bankCode(),
                                        "accountNumber", body.accountNumber(),
                                        "accountName", name)))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "BENEFICIARY_NOT_FOUND"));
    }

    @PostMapping("/transfers")
    ResponseEntity<?> transfer(@Valid @RequestBody TransferRequest body)
            throws InterruptedException {
        if (!PartnerData.supports(body.bankCode())) {
            return error(HttpStatus.UNPROCESSABLE_CONTENT, "BANK_NOT_SUPPORTED");
        }
        var order =
                new Order(
                        body.ref(),
                        body.bankCode(),
                        body.accountNumber(),
                        body.amount(),
                        body.note());
        var known = store.find(body.ref());
        if (known.isPresent()) {
            return replay(known.get(), order);
        }

        Scenario scenario = store.scenario();
        if (scenario == Scenario.NO_REPLY) {
            Thread.sleep(noReplyHold);
            return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
        }
        String reason = null;
        if (PartnerData.accountName(body.accountNumber()).isEmpty()) {
            reason = "BENEFICIARY_NOT_FOUND";
        } else if (scenario == Scenario.REJECT) {
            reason = "ACCOUNT_REJECTED";
        }
        var accepted =
                store.accept(order, reason == null ? Result.SUCCESS : Result.REJECTED, reason);
        if (!accepted.created()) {
            return replay(accepted.entry(), order);
        }
        log.info("transfer accepted ref={} result={}", body.ref(), accepted.entry().result());
        if (scenario == Scenario.DELAY) {
            Thread.sleep(delay);
        }
        Entry entry = accepted.entry();
        boolean processing = scenario == Scenario.DUPLICATE && reason == null;
        return ResponseEntity.ok(
                new TransferResponse(
                        body.ref(),
                        processing ? Result.PROCESSING : entry.result(),
                        entry.reasonCode(),
                        entry.partnerTxnId()));
    }

    @GetMapping("/transfers/{ref}")
    ResponseEntity<?> status(@PathVariable String ref) {
        log.info("transfer inquiry ref={}", Masking.sanitize(ref, 64));
        return store.find(ref)
                .<ResponseEntity<?>>map(e -> ResponseEntity.ok(response(e)))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "TRANSFER_NOT_FOUND"));
    }

    @GetMapping("/statement")
    Statement statement(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate date) {
        Instant from = date.atStartOfDay(ZONE).toInstant();
        Instant to = date.plusDays(1).atStartOfDay(ZONE).toInstant();
        var outbound =
                store.between(from, to).stream()
                        .map(e ->
                                new StatementItem(
                                        e.order().ref(),
                                        "OUTBOUND",
                                        e.order().bankCode(),
                                        e.order().amount(),
                                        e.result(),
                                        e.partnerTxnId(),
                                        e.at()));
        var inbound =
                store.inboundBetween(from, to).stream()
                        .map(e ->
                                new StatementItem(
                                        null,
                                        "INBOUND",
                                        e.bankCode(),
                                        e.amount(),
                                        e.result(),
                                        e.partnerTxnId(),
                                        e.at()));
        return new Statement(Stream.concat(outbound, inbound).toList());
    }

    private static ResponseEntity<?> replay(Entry entry, Order order) {
        return entry.order().equals(order)
                ? ResponseEntity.ok(response(entry))
                : error(HttpStatus.CONFLICT, "REF_CONFLICT");
    }

    private static TransferResponse response(Entry entry) {
        return new TransferResponse(
                entry.order().ref(), entry.result(), entry.reasonCode(), entry.partnerTxnId());
    }

    private static ResponseEntity<?> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).body(ErrorResponse.of(code, status.getReasonPhrase()));
    }
}
