import { api } from '@/shared/http/client'

export interface Notification {
  id: string
  transferRef: string
  direction: 'DEBIT' | 'CREDIT'
  amount: string
  currency: string
  balanceAfter: string | null
  note: string | null
  accountMasked: string
  counterpartyMasked: string
  occurredAt: string
  read: boolean
  /** Chỉ có ở thông báo liên ngân hàng; SENT là ghi nợ, REFUNDED và RECEIVED là ghi có. */
  kind?: 'SENT' | 'REFUNDED' | 'RECEIVED'
}

export interface NotificationPage {
  items: Notification[]
  page: number
  size: number
  hasNext: boolean
  unreadCount: number
}

export const notificationApi = {
  list: (page: number, size = 20) => api<NotificationPage>(`/notifications?page=${page}&size=${size}`),
  markRead: (id: string) => api<void>(`/notifications/${encodeURIComponent(id)}/read`, { method: 'POST' }),
  markAllRead: () => api<void>('/notifications/read-all', { method: 'POST' }),
}
