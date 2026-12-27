package vn.mini.bank.account.api;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.mini.bank.account.domain.AccountException;
import vn.mini.bank.common.error.ErrorResponse;

/** Đổi {@link AccountException} thành {@link ErrorResponse}; chỉ bắt đúng loại này. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class AccountExceptionHandler {

    @ExceptionHandler(AccountException.class)
    ResponseEntity<ErrorResponse> handle(AccountException e) {
        var code = e.code();
        var b = ResponseEntity.status(code.httpStatus()).header("Cache-Control", "no-store");
        if (e.retryAfterSeconds() > 0) {
            b.header("Retry-After", Long.toString(e.retryAfterSeconds()));
            return b.body(ErrorResponse.locked(code.name(), message(code), e.retryAfterSeconds()));
        }
        return b.body(ErrorResponse.of(code.name(), message(code)));
    }

    static String message(vn.mini.bank.account.domain.AccountErrorCode code) {
        return switch (code) {
            case IDEMPOTENCY_KEY_INVALID -> "Idempotency-Key thiếu hoặc sai định dạng";
            case UNAUTHENTICATED -> "Chưa xác thực hoặc phiên không hợp lệ";
            case ACCOUNT_NOT_FOUND -> "Không tìm thấy tài khoản";
            case ACCOUNT_LIMIT_REACHED -> "Đã đạt số tài khoản tối đa";
            case RATE_LIMITED -> "Quá nhiều yêu cầu, vui lòng thử lại sau";
            case SERVICE_UNAVAILABLE -> "Dịch vụ tạm thời không khả dụng, vui lòng thử lại sau";
            case INTERNAL_ERROR -> "Lỗi hệ thống";
        };
    }
}
