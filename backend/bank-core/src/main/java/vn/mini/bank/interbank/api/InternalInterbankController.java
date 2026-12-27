package vn.mini.bank.interbank.api;

import jakarta.validation.Valid;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.interbank.application.ReceiveInbound;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.InterbankRepository;
import vn.mini.bank.interbank.infra.InterbankEnabled;

/**
 * API cho gateway: lấy nội dung lệnh đi theo mã (sự kiện chỉ mang mã) và nhận lệnh đến. Nginx chặn
 * đường này từ ngoài.
 */
@RestController
@InterbankEnabled
class InternalInterbankController {

    record Order(
            UUID ref,
            String status,
            String bankCode,
            String accountNumber,
            String amount,
            String note) {}

    record InboundReply(String result, String reasonCode) {}

    private static final Logger log = LoggerFactory.getLogger(InternalInterbankController.class);

    private final InterbankRepository repository;
    private final ReceiveInbound receiveInbound;

    InternalInterbankController(InterbankRepository repository, ReceiveInbound receiveInbound) {
        this.repository = repository;
        this.receiveInbound = receiveInbound;
    }

    /** INT-02: gateway chuyển lệnh đến sau khi đã kiểm chữ ký đối tác. */
    @PostMapping("/internal/interbank/inbound")
    @PreAuthorize("hasRole('GATEWAY')")
    ResponseEntity<?> inbound(@Valid @RequestBody InboundRequest body) {
        var request =
                new ReceiveInbound.Request(
                        body.bankCode(),
                        body.partnerTxnId(),
                        body.accountNumber(),
                        Money.vnd(Long.parseLong(body.amount())),
                        blankToNull(body.note()),
                        blankToNull(body.senderName()));
        ReceiveInbound.Decision decision;
        try {
            decision = receiveInbound.receive(request);
        } catch (DataAccessException | TransactionException e) {
            // Lock timeout, DB lỗi: transaction đã rollback, đối tác gửi lại cùng mã (DD §4).
            log.warn("inbound failed: {}", e.getClass().getSimpleName());
            throw new InterbankException(InterbankErrorCode.SERVICE_UNAVAILABLE);
        }
        if (decision.outcome() == ReceiveInbound.Outcome.CONFLICT) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ErrorResponse.of("REF_CONFLICT", "Mã giao dịch đã dùng cho lệnh khác"));
        }
        return ResponseEntity.ok(
                new InboundReply(decision.outcome().name(), decision.reasonCode()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    @GetMapping("/internal/interbank/transfers/{ref}")
    @PreAuthorize("hasRole('GATEWAY')")
    ResponseEntity<?> order(@PathVariable UUID ref) {
        return repository
                .findById(ref)
                .<ResponseEntity<?>>map(t ->
                        ResponseEntity.ok(
                                new Order(
                                        t.id(),
                                        t.status().name(),
                                        t.bankCode(),
                                        t.externalAccount(),
                                        t.amount().amount().toBigInteger().toString(),
                                        t.note())))
                .orElseGet(() ->
                        ResponseEntity.status(HttpStatus.NOT_FOUND)
                                .body(
                                        ErrorResponse.of(
                                                "TRANSFER_NOT_FOUND", "Không tìm thấy lệnh")));
    }
}
