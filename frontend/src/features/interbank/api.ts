import type { InterbankPendingBody } from '@/features/transfer/pending'
import { api } from '@/shared/http/client'

export interface Bank {
  code: string
  name: string
}

export interface NameInquiry {
  bankCode: string
  accountNumber: string
  accountName: string
}

export type OrderStatus = 'PENDING_OTP' | 'PENDING' | 'COMPLETED' | 'FAILED'

export interface InterbankOrder {
  transferRef: string
  status: OrderStatus
  bankCode: string
  accountNumber: string // đã che
  accountName?: string
  amount: string
  note?: string
  createdAt: string
  completedAt?: string
  errorCode?: string
  otp?: string // chỉ có ở demo, không có khi replay
}

export const interbankApi = {
  banks: () => api<Bank[]>('/interbank/banks'),
  nameInquiry: (bankCode: string, accountNumber: string) =>
    api<NameInquiry>('/interbank/name-inquiry', {
      method: 'POST',
      body: JSON.stringify({ bankCode, accountNumber }),
    }),
  create: (idempotencyKey: string, body: InterbankPendingBody) =>
    api<InterbankOrder>('/interbank/transfers', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify(body),
    }),
  confirm: (ref: string, otp: string) =>
    api<InterbankOrder>(`/interbank/transfers/${encodeURIComponent(ref)}/confirm`, {
      method: 'POST',
      body: JSON.stringify({ otp }),
    }),
  get: (ref: string) => api<InterbankOrder>(`/interbank/transfers/${encodeURIComponent(ref)}`),
}
