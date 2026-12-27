package vn.mini.bank.interbank.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.security.Principal;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.interbank.application.NameInquiry;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.interbank.infra.InterbankProperties;

/**
 * Danh sách ngân hàng và tra tên (DD §2). Tính năng tắt thì không có controller này: 404, giao diện
 * dựa vào đó để ẩn lựa chọn liên ngân hàng.
 */
@RestController
@InterbankEnabled
@RequestMapping("/interbank")
class InterbankDirectoryController {

    record BankResponse(String code, String name) {}

    record NameResponse(String bankCode, String accountNumber, String accountName) {
        @Override
        public String toString() {
            return "NameResponse[redacted]";
        }
    }

    private final NameInquiry inquiry;
    private final List<BankResponse> banks;
    private final Validator validator;

    InterbankDirectoryController(
            NameInquiry inquiry, InterbankProperties properties, Validator validator) {
        this.inquiry = inquiry;
        this.banks =
                properties.banks().stream().map(b -> new BankResponse(b.code(), b.name())).toList();
        this.validator = validator;
    }

    @GetMapping("/banks")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public List<BankResponse> banks() {
        return banks;
    }

    @PostMapping("/name-inquiry")
    @PreAuthorize("hasAnyRole('CUSTOMER','ADMIN')")
    public ResponseEntity<?> nameInquiry(
            Principal principal, @RequestBody NameInquiryRequest body, HttpServletRequest http) {
        List<ErrorResponse.Detail> details =
                validator.validate(body).stream()
                        .map(v ->
                                new ErrorResponse.Detail(
                                        v.getPropertyPath().toString(), v.getMessage()))
                        .sorted(Comparator.comparing(ErrorResponse.Detail::field))
                        .toList();
        if (!details.isEmpty()) {
            var code = InterbankErrorCode.VALIDATION_ERROR;
            return ResponseEntity.badRequest()
                    .body(ErrorResponse.withDetails(code.name(), code.message(), details));
        }
        String name =
                inquiry.accountName(
                        UUID.fromString(principal.getName()),
                        body.bankCode(),
                        body.accountNumber(),
                        http.getRemoteAddr());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(new NameResponse(body.bankCode(), body.accountNumber(), name));
    }
}
