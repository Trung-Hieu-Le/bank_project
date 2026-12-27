import { ApiRequestError } from '@/shared/types/api'

// Giá trị khớp IamLimits (backend): PASSWORD_MIN_CHARS, PASSWORD_MAX_BYTES, DISPLAY_NAME_MAX.
const PASSWORD_MIN = 8
const PASSWORD_MAX_BYTES = 72
const DISPLAY_NAME_MAX = 100
const NOTE_MAX = 140

// DD internal-transfer-ui §5: không hiển thị thông điệp thô của server cho lỗi nghiệp vụ.
const CODE_MESSAGES: Record<string, string> = {
  INSUFFICIENT_FUNDS: 'Số dư không đủ',
  PER_TRANSFER_LIMIT_EXCEEDED: 'Vượt hạn mức mỗi lệnh',
  DAILY_LIMIT_EXCEEDED: 'Vượt hạn mức trong ngày',
  SOURCE_ACCOUNT_INACTIVE: 'Tài khoản nguồn không hoạt động',
  DESTINATION_NOT_AVAILABLE: 'Không thể chuyển tới số tài khoản này',
  SAME_ACCOUNT: 'Không thể chuyển cho chính tài khoản nguồn',
  CURRENCY_MISMATCH: 'Khác loại tiền',
  OTP_INVALID: 'OTP không đúng',
  OTP_EXPIRED: 'OTP đã hết hạn, hãy tạo lệnh mới',
  TRANSFER_LOCKED: 'Chuyển tiền đang bị khóa tạm thời',
  RATE_LIMITED: 'Thao tác quá nhanh',
  REQUEST_IN_PROGRESS: 'Lệnh đang được xử lý, vui lòng chờ',
  IDEMPOTENCY_KEY_REUSED: 'Nội dung lệnh đã thay đổi, hãy kiểm tra lại',
  SERVICE_UNAVAILABLE: 'Hệ thống tạm thời bận, thử lại',
  ACCOUNT_LIMIT_REACHED: 'Bạn đã đạt số tài khoản tối đa',
  IDEMPOTENCY_KEY_INVALID: 'Yêu cầu không hợp lệ, hãy tải lại trang và thử lại',
  ACCOUNT_NOT_FOUND: 'Không tìm thấy tài khoản',
  TRANSFER_NOT_FOUND: 'Không tìm thấy lệnh chuyển',
  UNAUTHENTICATED: 'Phiên đăng nhập đã hết hạn, hãy đăng nhập lại',
  FORBIDDEN: 'Bạn không có quyền thực hiện thao tác này',
  MALFORMED_REQUEST: 'Yêu cầu không hợp lệ',
  VALIDATION_ERROR: 'Dữ liệu chưa hợp lệ, kiểm tra lại các trường bên dưới',
  PHONE_ALREADY_REGISTERED: 'Số điện thoại này đã được đăng ký',
  INVALID_CREDENTIALS: 'Số điện thoại hoặc mật khẩu không đúng',
  INVALID_REFRESH_TOKEN: 'Phiên đăng nhập không hợp lệ, hãy đăng nhập lại',
  INVALID_OLD_PASSWORD: 'Mật khẩu cũ không đúng',
  ACCOUNT_LOCKED: 'Tài khoản đang bị khóa tạm thời do nhập sai nhiều lần',
  PAYLOAD_TOO_LARGE: 'Dữ liệu gửi lên quá lớn',
  BENEFICIARY_NOT_FOUND: 'Không tìm thấy tài khoản người nhận',
  BANK_NOT_SUPPORTED: 'Ngân hàng không được hỗ trợ',
  PARTNER_UNAVAILABLE: 'Ngân hàng nhận tạm thời không phản hồi, thử lại sau',
  PARTNER_REJECTED: 'Ngân hàng nhận từ chối lệnh, tiền đã được hoàn về tài khoản nguồn',
}

const UNKNOWN = 'Có lỗi xảy ra'

// Khóa "field.rule" ưu tiên hơn "rule", vì cùng mã (PATTERN, REQUIRED) mang nghĩa khác theo trường.
const RULE_MESSAGES: Record<string, string> = {
  PASSWORD_TOO_SHORT: `Mật khẩu phải có ít nhất ${PASSWORD_MIN} ký tự`,
  PASSWORD_TOO_LONG: `Mật khẩu quá dài (tối đa ${PASSWORD_MAX_BYTES} byte)`,
  PASSWORD_NEEDS_LETTER_AND_DIGIT: 'Mật khẩu phải có cả chữ và số',
  PHONE_INVALID: 'Số điện thoại di động Việt Nam không hợp lệ (ví dụ 0345 123 456 hoặc +84 345 123 456)',
  DISPLAY_NAME_TOO_LONG: `Tên hiển thị tối đa ${DISPLAY_NAME_MAX} ký tự`,
  DISPLAY_NAME_INVALID_CHARS: 'Tên hiển thị chứa ký tự không được phép',
  'phone.REQUIRED': 'Vui lòng nhập số điện thoại',
  'password.REQUIRED': 'Vui lòng nhập mật khẩu',
  'oldPassword.REQUIRED': 'Vui lòng nhập mật khẩu cũ',
  'newPassword.REQUIRED': 'Vui lòng nhập mật khẩu mới',
  'sourceAccountId.REQUIRED': 'Vui lòng chọn tài khoản nguồn',
  'destinationAccountNumber.REQUIRED': 'Vui lòng nhập số tài khoản nhận',
  'destinationAccountNumber.PATTERN': 'Số tài khoản nhận phải gồm đúng 12 chữ số',
  'amount.REQUIRED': 'Vui lòng nhập số tiền',
  'amount.PATTERN': 'Số tiền chỉ gồm chữ số, không bắt đầu bằng 0',
  'bankCode.REQUIRED': 'Vui lòng chọn ngân hàng nhận',
  'bankCode.PATTERN': 'Mã ngân hàng không hợp lệ',
  'accountNumber.REQUIRED': 'Vui lòng nhập số tài khoản nhận',
  'accountNumber.PATTERN': 'Số tài khoản nhận phải gồm 6 đến 19 chữ số',
  'note.CONTROL_CHARS': 'Ghi chú chứa ký tự không được phép',
  'note.TOO_LONG': `Ghi chú tối đa ${NOTE_MAX} ký tự`,
}

export function messageFor(code: string): string {
  return CODE_MESSAGES[code] ?? UNKNOWN
}

/** Câu hiển thị cho một vi phạm; mã lạ → null để người gọi rơi về thông báo chung. */
export function ruleMessage(field: string, rule: string): string | null {
  return RULE_MESSAGES[`${field}.${rule}`] ?? RULE_MESSAGES[rule] ?? null
}

/** `details[]` → câu theo từng trường (mỗi trường có thể nhiều câu). Rule lạ bị bỏ qua. */
export function fieldErrorsOf(e: unknown): Record<string, string[]> {
  const out: Record<string, string[]> = {}
  if (!(e instanceof ApiRequestError)) return out
  for (const d of e.error.details ?? []) {
    const m = ruleMessage(d.field, d.rule)
    if (m && !(out[d.field] ?? []).includes(m)) (out[d.field] ??= []).push(m)
  }
  return out
}

/** Thông báo chung cho một lỗi API. `fallback` dùng khi không phải lỗi từ máy chủ. */
export function describeError(e: unknown, fallback = 'Không kết nối được máy chủ'): string {
  if (e instanceof ApiRequestError) {
    const base = messageFor(e.error.code)
    if (e.error.code === 'ACCOUNT_LOCKED' && e.error.retryAfterSeconds) {
      return `${base}, thử lại sau ${Math.ceil(e.error.retryAfterSeconds / 60)} phút`
    }
    return base === UNKNOWN && e.error.correlationId ? `${base} (mã ${e.error.correlationId})` : base
  }
  return fallback
}
