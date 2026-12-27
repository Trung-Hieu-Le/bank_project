package vn.mini.bank.iam.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import vn.mini.bank.common.error.ErrorResponse;
import vn.mini.bank.iam.application.SecurityEvent;
import vn.mini.bank.iam.application.SecurityEventPublisher;
import vn.mini.bank.iam.domain.AccountLockedException;
import vn.mini.bank.iam.domain.IamErrorCode;
import vn.mini.bank.iam.domain.IamException;
import vn.mini.bank.iam.domain.SessionStoreUnavailableException;

/**
 * Đưa mọi lỗi về {@link ErrorResponse} (DD §4). Thông báo cố định, không lộ stack/SQL/giá trị người
 * dùng nhập. Lỗi không lường trước → 500 {@code INTERNAL_ERROR} (chi tiết chỉ nằm trong log).
 */
@RestControllerAdvice
class IamExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(IamExceptionHandler.class);

    private final SecurityEventPublisher events;

    IamExceptionHandler(SecurityEventPublisher events) {
        this.events = events;
    }

    @ExceptionHandler(IamException.class)
    ResponseEntity<Object> handleIam(IamException e) {
        return switch (e.code()) {
            case PHONE_ALREADY_REGISTERED ->
                    body(HttpStatus.CONFLICT, e.code(), "Số điện thoại đã được đăng ký");
            case INVALID_CREDENTIALS ->
                    body(HttpStatus.UNAUTHORIZED, e.code(), "Sai số điện thoại hoặc mật khẩu");
            case INVALID_OLD_PASSWORD ->
                    body(HttpStatus.BAD_REQUEST, e.code(), "Mật khẩu hiện tại không đúng");
            case UNAUTHENTICATED ->
                    ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                            .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                            .body(
                                    ErrorResponse.of(
                                            e.code().name(),
                                            "Chưa xác thực hoặc phiên không hợp lệ"));
            case INVALID_REFRESH_TOKEN ->
                    body(HttpStatus.UNAUTHORIZED, e.code(), "Refresh token không hợp lệ");
            case ACCOUNT_LOCKED -> locked((AccountLockedException) e);
            default -> internal();
        };
    }

    /** Kho phiên lỗi: từ chối (fail-closed), không lộ nguyên nhân. */
    @ExceptionHandler(SessionStoreUnavailableException.class)
    ResponseEntity<Object> handleStoreUnavailable(SessionStoreUnavailableException e) {
        events.sessionStoreError();
        log.warn("Session store unavailable", e);
        return body(
                HttpStatus.SERVICE_UNAVAILABLE,
                IamErrorCode.SERVICE_UNAVAILABLE,
                "Dịch vụ tạm thời không khả dụng, vui lòng thử lại sau");
    }

    private static ResponseEntity<Object> locked(AccountLockedException e) {
        return ResponseEntity.status(HttpStatus.LOCKED)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()))
                .body(
                        ErrorResponse.locked(
                                IamErrorCode.ACCOUNT_LOCKED.name(),
                                "Tài khoản tạm thời bị khóa do nhập sai nhiều lần",
                                e.retryAfterSeconds()));
    }

    /**
     * Thiếu vai trò ở {@code @PreAuthorize}: 403 (người chưa xác thực đã bị filter chặn từ trước).
     */
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(HttpServletRequest request) {
        var caller = request.getUserPrincipal();
        events.publish(
                SecurityEvent.accessDenied(
                        caller == null ? null : UUID.fromString(caller.getName()),
                        request.getRequestURI()));
        return body(HttpStatus.FORBIDDEN, IamErrorCode.FORBIDDEN, "Không đủ quyền");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception e) {
        log.error("Unexpected error", e); // correlationId nằm trong MDC
        return internal();
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<ErrorResponse.Detail> details =
                ex.getBindingResult().getFieldErrors().stream()
                        .map(f -> new ErrorResponse.Detail(f.getField(), f.getDefaultMessage()))
                        .toList();
        return ResponseEntity.badRequest()
                .body(
                        ErrorResponse.withDetails(
                                IamErrorCode.VALIDATION_ERROR.name(),
                                "Dữ liệu không hợp lệ",
                                details));
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        return body(HttpStatus.BAD_REQUEST, IamErrorCode.MALFORMED_REQUEST, "Yêu cầu không hợp lệ");
    }

    /** Lỗi framework còn lại (404, 405, 415...) cũng dùng {@link ErrorResponse}. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex,
            Object responseBody,
            HttpHeaders headers,
            HttpStatusCode statusCode,
            WebRequest request) {
        IamErrorCode code =
                switch (statusCode.value()) {
                    case 404 -> IamErrorCode.NOT_FOUND;
                    case 405 -> IamErrorCode.METHOD_NOT_ALLOWED;
                    case 415 -> IamErrorCode.UNSUPPORTED_MEDIA_TYPE;
                    case 400 -> IamErrorCode.MALFORMED_REQUEST;
                    default -> IamErrorCode.INTERNAL_ERROR;
                };
        String msg = code == IamErrorCode.INTERNAL_ERROR ? "Lỗi hệ thống" : "Yêu cầu không hợp lệ";
        return ResponseEntity.status(statusCode)
                .headers(headers)
                .body(ErrorResponse.of(code.name(), msg));
    }

    private static ResponseEntity<Object> internal() {
        return body(HttpStatus.INTERNAL_SERVER_ERROR, IamErrorCode.INTERNAL_ERROR, "Lỗi hệ thống");
    }

    private static ResponseEntity<Object> body(HttpStatus s, IamErrorCode code, String message) {
        return ResponseEntity.status(s).body(ErrorResponse.of(code.name(), message));
    }
}
