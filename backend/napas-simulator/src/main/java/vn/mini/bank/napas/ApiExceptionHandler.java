package vn.mini.bank.napas;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import vn.mini.bank.common.error.ErrorResponse;

/**
 * Mọi lỗi trả body theo error model chung thay vì {@code sendError}, để phản hồi vẫn được ký (DD
 * §2).
 */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex,
            Object body,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        String code = status.is4xxClientError() ? "VALIDATION_ERROR" : "INTERNAL_ERROR";
        return new ResponseEntity<>(ErrorResponse.of(code, "Invalid request"), headers, status);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ErrorResponse> unexpected(RuntimeException ex) {
        logger.error("unexpected error: " + ex.getClass().getSimpleName());
        return ResponseEntity.internalServerError()
                .body(ErrorResponse.of("INTERNAL_ERROR", "Internal error"));
    }
}
