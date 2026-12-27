package vn.mini.bank.interbank.api;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.interbank.domain.InterbankErrorCode;
import vn.mini.bank.interbank.domain.InterbankException;
import vn.mini.bank.interbank.infra.InterbankEnabled;
import vn.mini.bank.transfer.PolicyViolationException;

@RestControllerAdvice
@InterbankEnabled
@Order(Ordered.HIGHEST_PRECEDENCE)
class InterbankExceptionHandler {

    @ExceptionHandler(InterbankException.class)
    ResponseEntity<ErrorResponse> handle(InterbankException e) {
        return body(e.code(), 0);
    }

    @ExceptionHandler(PolicyViolationException.class)
    ResponseEntity<ErrorResponse> handle(PolicyViolationException e) {
        return body(InterbankErrorCode.valueOf(e.reason().name()), e.retryAfterSeconds());
    }

    private static ResponseEntity<ErrorResponse> body(InterbankErrorCode code, long retryAfter) {
        var builder = ResponseEntity.status(code.httpStatus()).header("Cache-Control", "no-store");
        if (retryAfter > 0) {
            return builder.header("Retry-After", Long.toString(retryAfter))
                    .body(ErrorResponse.locked(code.name(), code.message(), retryAfter));
        }
        return builder.body(ErrorResponse.of(code.name(), code.message()));
    }
}
