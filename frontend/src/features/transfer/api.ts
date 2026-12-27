import { api } from '@/shared/http/client'

export interface CreateTransferBody {
  sourceAccountId: string
  destinationAccountNumber: string
  amount: string
  note?: string
}

export interface Transfer {
  transferRef: string
  status: 'COMPLETED' | 'PENDING_OTP' | 'FAILED'
  amount: string
  sourceAccountId: string
  destinationAccountMasked: string
  note?: string
  createdAt: string
  completedAt?: string
  otpExpiresAt?: string
  errorCode?: string
  otp?: string // chỉ có khi server bật TRANSFER_OTP_EXPOSE (demo)
}

export const transferApi = {
  create: (idempotencyKey: string, body: CreateTransferBody) =>
    api<Transfer>('/transfers', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify(body),
    }),
  confirm: (ref: string, otp: string) =>
    api<Transfer>(`/transfers/${encodeURIComponent(ref)}/confirm`, {
      method: 'POST',
      body: JSON.stringify({ otp }),
    }),
}
