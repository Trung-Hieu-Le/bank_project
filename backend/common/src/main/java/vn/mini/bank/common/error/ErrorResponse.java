package vn.mini.bank.common.error;

import java.util.List;
import vn.mini.bank.common.web.CorrelationIdFilter;

/**
 * Định dạng lỗi chung của API: {@code code} ổn định, {@code message} không lộ chi tiết nội bộ
 * (stack, SQL). {@code details} và {@code retryAfterSeconds} có thể rỗng/null: cấu hình Jackson bỏ
 * giá trị null/rỗng khi ghi JSON.
 */
public record ErrorResponse(
        String code,
        String message,
        String correlationId,
        List<Detail> details,
        Long retryAfterSeconds) {

    /** Một vi phạm validation: tên trường và mã quy tắc (không chứa giá trị người dùng nhập). */
    public record Detail(String field, String rule) {}

    public static ErrorResponse of(String code, String message) {
        return new ErrorResponse(code, message, CorrelationIdFilter.current(), List.of(), null);
    }

    public static ErrorResponse withDetails(String code, String message, List<Detail> details) {
        return new ErrorResponse(
                code, message, CorrelationIdFilter.current(), List.copyOf(details), null);
    }

    public static ErrorResponse locked(String code, String message, long retryAfterSeconds) {
        return new ErrorResponse(
                code, message, CorrelationIdFilter.current(), List.of(), retryAfterSeconds);
    }
}
