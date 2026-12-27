/** Khớp ErrorResponse của backend (common/error): mã lỗi ổn định + correlationId. */
export interface ApiError {
  code: string
  message: string
  correlationId?: string
  details?: { field: string; rule: string }[]
  retryAfterSeconds?: number
  transferRef?: string
  status?: string
}

export class ApiRequestError extends Error {
  constructor(
    public status: number,
    public error: ApiError,
  ) {
    super(error.message)
  }
}
