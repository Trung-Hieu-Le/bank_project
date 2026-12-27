import { api } from '@/shared/http/client'

export interface Profile {
  id: string
  phone: string
  displayName: string
  role: string
  createdAt: string
}

export interface Account {
  accountId: string
  accountNumberMasked: string
  currency: string
  balance: string
  status: string
}

export interface HistoryItem {
  transferRef: string
  direction: 'DEBIT' | 'CREDIT'
  counterpartyMasked: string
  amount: string
  completedAt: string
  type?: 'INTERNAL' | 'INTERBANK'
  status?: 'PENDING' | 'COMPLETED' | 'FAILED'
  bankCode?: string
  /** REVERSAL là dòng hoàn tiền (cùng transferRef với dòng chuyển đi). */
  postingKind?: 'ORIGINAL' | 'REVERSAL'
}

export interface HistoryPage {
  items: HistoryItem[]
  page: number
  size: number
  hasNext: boolean
}

export const accountApi = {
  me: () => api<Profile>('/me'),
  list: () => api<Account[]>('/accounts'),
  number: (accountId: string) =>
    api<{ accountId: string; accountNumber: string }>(`/accounts/${encodeURIComponent(accountId)}/number`),
  open: (idempotencyKey: string) =>
    api<Account>('/accounts', { method: 'POST', headers: { 'Idempotency-Key': idempotencyKey } }),
  history: (accountId: string, page: number, size = 20) =>
    api<HistoryPage>(`/accounts/${encodeURIComponent(accountId)}/transactions?page=${page}&size=${size}`),
}
