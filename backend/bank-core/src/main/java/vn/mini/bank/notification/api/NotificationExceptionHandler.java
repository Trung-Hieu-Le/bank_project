package vn.mini.bank.notification.api;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.notification.domain.NotificationNotFoundException;

/** Ưu tiên hơn handler chung của {@code iam}, chỉ bắt đúng lỗi của module này. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class NotificationExceptionHandler {

    @ExceptionHandler(NotificationNotFoundException.class)
    ResponseEntity<ErrorResponse> handle() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .header("Cache-Control", "no-store")
                .body(ErrorResponse.of("NOTIFICATION_NOT_FOUND", "Không tìm thấy thông báo"));
    }
}
