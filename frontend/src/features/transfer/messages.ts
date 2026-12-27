import { ApiRequestError } from '@/shared/types/api'

export { describeError, messageFor } from '@/shared/errors'

export const ALREADY_HANDLED = 'Lệnh trước đã được xử lý, hãy kiểm tra lịch sử giao dịch trước khi tạo lệnh mới'

/**
 * Chỉ bỏ Idempotency-Key khi server đã trả kết quả dứt khoát (400/404/422: lệnh bị từ chối).
 * Mọi trường hợp còn lại (lỗi mạng, 5xx kể cả 502/504 của nginx, 409, 429, mã lạ) có thể là lệnh đã
 * commit mà phản hồi bị mất, nên gửi lại phải dùng CÙNG key để không chuyển hai lần.
 */
export function isDefinitiveRejection(e: unknown): boolean {
  return e instanceof ApiRequestError && [400, 404, 422].includes(e.status)
}

/** Lỗi mạng, phản hồi hỏng hay 5xx: lệnh có thể đã chạy, không được báo như thất bại. */
export function isUnknownOutcome(e: unknown): boolean {
  return !(e instanceof ApiRequestError) || e.status >= 500
}
