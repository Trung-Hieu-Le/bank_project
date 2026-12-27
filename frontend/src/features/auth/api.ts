import { api } from '@/shared/http/client'

export interface TokenPair {
  accessToken: string
  refreshToken: string
}

export const authApi = {
  login: (phone: string, password: string) =>
    api<TokenPair>('/auth/login', { method: 'POST', body: JSON.stringify({ phone, password }) }),
  register: (phone: string, password: string, displayName: string) =>
    api<unknown>('/auth/register', { method: 'POST', body: JSON.stringify({ phone, password, displayName }) }),
  logout: (refreshToken: string) =>
    api<void>('/auth/logout', { method: 'POST', body: JSON.stringify({ refreshToken }) }),
}
