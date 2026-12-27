package vn.mini.bank.interbank.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.security.Principal;
import java.util.Comparator;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.common.money.Money;
import vn.mini.bank.common.web.CorrelationIdFilter;
import vn.mini.bank.interbank.application.CreateOutboundCommand;
import vn.mini.bank.interbank.application.OutboundResult;
import vn.mini.bank.interbank.application.OutboundTransferService;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.domain.InterbankTransfer.Status;
import vn.mini.bank.interbank.infra.InterbankEnabled;

/** API-03, API-04, API-05. Danh tính chỉ lấy từ JWT. */
@RestController
@InterbankEnabled
@RequestMapping("/interbank/transfers")
class InterbankController {

    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]{16,64}$");
    private static final Pattern OTP = Pattern.compile("^[0-9]{6}$");
    private static final String PARTNER_REJECTED = "PARTNER_REJECTED";

    record ConfirmRequest(String otp) {
        @Override
        public String toString() {
            return "ConfirmRequest[redacted]";
        }
    }

    private final OutboundTransferService transfers;
    private final Validator validator;

    InterbankController(OutboundTransferService transfers, Validator validator) {
        this.transfers = transfers;
        this.validator = validator;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> create(
            Principal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody CreateInterbankRequest body,
            HttpServletRequest http) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new InterbankException(InterbankErrorCode.IDEMPOTENCY_KEY_INVALID);
        }
        List<ErrorResponse.Detail> details =
                validator.validate(body).stream()
                        .map(v ->
                                new ErrorResponse.Detail(
                                        v.getPropertyPath().toString(), v.getMessage()))
                        .sorted(Comparator.comparing(ErrorResponse.Detail::field))
                        .toList();
        if (details.isEmpty()
                && body.note() != null
                && body.note().codePoints().anyMatch(InterbankController::unprintable)) {
            details = List.of(new ErrorResponse.Detail("note", "CONTROL_CHARS"));
        }
        if (!details.isEmpty()) {
            var code = InterbankErrorCode.VALIDATION_ERROR;
            return ResponseEntity.badRequest()
                    .body(ErrorResponse.withDetails(code.name(), code.message(), details));
        }
        return respond(
                transfers.create(
                        new CreateOutboundCommand(
                                UUID.fromString(principal.getName()),
                                key,
                                body.sourceAccountId(),
                                body.bankCode(),
                                body.accountNumber(),
                                Money.parseApiVnd(body.amount()),
                                body.note() == null || body.note().isBlank()
                                        ? null
                                        : body.note().strip(),
                                http.getRemoteAddr())));
    }

    @PostMapping("/{ref}/confirm")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> confirm(
            Principal principal,
            @PathVariable UUID ref,
            @RequestBody ConfirmRequest body,
            HttpServletRequest http) {
        if (body == null || body.otp() == null || !OTP.matcher(body.otp()).matches()) {
            throw new InterbankException(InterbankErrorCode.OTP_INVALID);
        }
        return respond(
                transfers.confirm(
                        UUID.fromString(principal.getName()),
                        ref,
                        body.otp(),
                        http.getRemoteAddr()));
    }

    @GetMapping("/{ref}")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<InterbankResponse> get(
            Principal principal, @PathVariable UUID ref, HttpServletRequest http) {
        var t = transfers.get(UUID.fromString(principal.getName()), ref, http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(InterbankResponse.from(t, null));
    }

    /** Ký tự điều khiển, hoặc surrogate lẻ (cặp hợp lệ đã được {@code codePoints()} ghép lại). */
    private static boolean unprintable(int codePoint) {
        return Character.isISOControl(codePoint)
                || Character.getType(codePoint) == Character.SURROGATE;
    }

    /** 202 đang chờ; 200 đã ở trạng thái cuối; lệnh bị từ chối ngay trả mã lỗi của nó. */
    private static ResponseEntity<?> respond(OutboundResult r) {
        var t = r.transfer();
        boolean rejected = t.status() == Status.FAILED && !PARTNER_REJECTED.equals(t.errorCode());
        var code = rejected ? InterbankErrorCode.valueOf(t.errorCode()) : null;
        int status =
                rejected
                        ? code.httpStatus()
                        : t.status() == Status.PENDING || t.status() == Status.PENDING_OTP
                                ? 202
                                : 200;
        var builder = ResponseEntity.status(status).header("Cache-Control", "no-store");
        if (r.replayed()) {
            builder.header("Idempotent-Replay", "true");
        }
        return rejected
                ? builder.body(
                        new FailedInterbankBody(
                                code.name(),
                                code.message(),
                                CorrelationIdFilter.current(),
                                t.id(),
                                t.status().name()))
                : builder.body(InterbankResponse.from(t, r.otp()));
    }
}
