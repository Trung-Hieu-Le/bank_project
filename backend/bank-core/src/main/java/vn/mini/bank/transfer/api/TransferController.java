package vn.mini.bank.transfer.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.transfer.application.ConfirmTransferService;
import vn.mini.bank.transfer.application.CreateTransferCommand;
import vn.mini.bank.transfer.application.TransferQueryService;
import vn.mini.bank.transfer.application.TransferResult;
import vn.mini.bank.transfer.application.TransferService;
import vn.mini.bank.transfer.domain.TransferErrorCode;
import vn.mini.bank.transfer.domain.TransferException;
import vn.mini.bank.transfer.domain.TransferStatus;

/**
 * API-01, API-03, API-04. Danh tính lấy từ {@code Principal} (= {@code sub} của JWT), không bao giờ
 * từ body/query. Thứ tự kiểm đầu vào theo DD §3.2: quyền → {@code Idempotency-Key} → body.
 */
@RestController
class TransferController {

    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]{16,64}$");
    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_PAGE = 100_000;

    private static final Pattern OTP = Pattern.compile("^[0-9]{6}$");

    private final TransferService transfers;
    private final ConfirmTransferService confirmations;
    private final TransferQueryService queries;
    private final Validator validator;

    TransferController(
            TransferService transfers,
            ConfirmTransferService confirmations,
            TransferQueryService queries,
            Validator validator) {
        this.transfers = transfers;
        this.confirmations = confirmations;
        this.queries = queries;
        this.validator = validator;
    }

    @PostMapping("/transfers")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> create(
            Principal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody CreateTransferRequest body,
            HttpServletRequest http) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new TransferException(TransferErrorCode.IDEMPOTENCY_KEY_INVALID);
        }
        var violations = validator.validate(body);
        if (!violations.isEmpty()) {
            return validationError(
                    violations.stream()
                            .map(v ->
                                    new ErrorResponse.Detail(
                                            v.getPropertyPath().toString(), v.getMessage()))
                            .sorted(java.util.Comparator.comparing(ErrorResponse.Detail::field))
                            .toList());
        }
        if (containsControlChars(body.note())) {
            return validationError(List.of(new ErrorResponse.Detail("note", "CONTROL_CHARS")));
        }
        TransferResult r =
                transfers.create(
                        new CreateTransferCommand(
                                UUID.fromString(principal.getName()),
                                key,
                                body.sourceAccountId(),
                                body.destinationAccountNumber(),
                                Money.parseApiVnd(body.amount()),
                                body.note() == null || body.note().isBlank()
                                        ? null
                                        : body.note().strip(),
                                http.getRemoteAddr()));
        return respond(r);
    }

    @PostMapping("/transfers/{ref}/confirm")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> confirm(
            Principal principal,
            @PathVariable UUID ref,
            @RequestBody ConfirmTransferRequest body,
            HttpServletRequest http) {
        if (body == null || body.otp() == null || !OTP.matcher(body.otp()).matches()) {
            throw new TransferException(TransferErrorCode.OTP_INVALID);
        }
        return respond(
                confirmations.confirm(
                        UUID.fromString(principal.getName()),
                        ref,
                        body.otp(),
                        http.getRemoteAddr()));
    }

    private static ResponseEntity<?> respond(TransferResult r) {
        var view = r.view();
        if (view.status() == TransferStatus.FAILED) {
            var code = TransferErrorCode.valueOf(view.errorCode());
            return ResponseEntity.status(r.httpStatus())
                    .header("Cache-Control", "no-store")
                    .headers(h -> replayHeader(h, r))
                    .body(
                            new FailedTransferBody(
                                    code.name(),
                                    Messages.of(code),
                                    CorrelationIdFilter.current(),
                                    view.transferRef(),
                                    TransferStatus.FAILED.name()));
        }
        return ResponseEntity.status(r.httpStatus())
                .header("Cache-Control", "no-store")
                .headers(h -> replayHeader(h, r))
                .body(TransferResponse.from(view, r.otp()));
    }

    @GetMapping("/transfers/{ref}")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<TransferResponse> get(
            Principal principal, @PathVariable UUID ref, HttpServletRequest http) {
        var view = queries.get(ref, UUID.fromString(principal.getName()), http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(TransferResponse.from(view));
    }

    @GetMapping("/accounts/{id}/transactions")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> history(
            Principal principal,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest http) {
        if (page < 0 || page > MAX_PAGE || size < 1 || size > MAX_PAGE_SIZE) {
            return validationError(
                    List.of(new ErrorResponse.Detail(page < 0 ? "page" : "size", "OUT_OF_RANGE")));
        }
        var p =
                queries.history(
                        id, UUID.fromString(principal.getName()), page, size, http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(
                        new PageResponse<>(
                                p.items().stream().map(HistoryItem::from).toList(),
                                p.page(),
                                p.size(),
                                p.hasNext()));
    }

    private static void replayHeader(org.springframework.http.HttpHeaders h, TransferResult r) {
        if (r.replayed()) {
            h.add("Idempotent-Replay", "true");
        }
    }

    private static boolean containsControlChars(String s) {
        return s != null && s.codePoints().anyMatch(Character::isISOControl);
    }

    private static ResponseEntity<ErrorResponse> validationError(List<ErrorResponse.Detail> d) {
        return ResponseEntity.badRequest()
                .body(
                        ErrorResponse.withDetails(
                                TransferErrorCode.VALIDATION_ERROR.name(),
                                Messages.of(TransferErrorCode.VALIDATION_ERROR),
                                d));
    }
}
