package vn.mini.bank.transfer.api;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.transfer.domain.TransferException;

/**
 * Đổi {@link TransferException} thành {@link ErrorResponse}. Ưu tiên cao hơn handler chung của
 * {@code iam} (có {@code @ExceptionHandler(Exception.class)}), nhưng chỉ bắt đúng loại này.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class TransferExceptionHandler {

    @ExceptionHandler(TransferException.class)
    ResponseEntity<ErrorResponse> handle(TransferException e) {
        var code = e.code();
        var b = ResponseEntity.status(code.httpStatus()).header("Cache-Control", "no-store");
        if (e.retryAfterSeconds() > 0) {
            b.header("Retry-After", Long.toString(e.retryAfterSeconds()));
        }
        if (e.retryAfterSeconds() > 0) {
            return b.body(
                    ErrorResponse.locked(code.name(), Messages.of(code), e.retryAfterSeconds()));
        }
        return b.body(ErrorResponse.of(code.name(), Messages.of(code)));
    }
}
