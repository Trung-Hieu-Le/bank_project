import { ApiRequestError, type ApiError } from '@/shared/types/api'

// Access token chỉ giữ trong bộ nhớ (không localStorage) để giảm rủi ro XSS đánh cắp token.
let accessToken: string | null = null
let refreshToken: string | null = null
let onSessionLost: () => void = () => {}

export function setTokens(access: string | null, refresh: string | null) {
  accessToken = access
  refreshToken = refresh
}
/** Chỉ dùng để xác thực WebSocket (không gắn được header). */
export function getAccessToken() {
  return accessToken
}
/** Refresh token chỉ lưu ở đây vì nó đổi sau mỗi lần refresh. */
export function getRefreshToken() {
  return refreshToken
}
/** Chờ lần refresh đang chạy (nếu có) để đọc đúng refresh token mới nhất. */
export async function settleRefresh() {
  await refreshing
}
export function onSessionExpired(cb: () => void) {
  onSessionLost = cb
}

async function send(path: string, init: RequestInit): Promise<Response> {
  const headers = new Headers(init.headers)
  headers.set('Content-Type', 'application/json')
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`)
  return fetch(`/api${path}`, { ...init, headers })
}

// Một lần refresh dùng chung: nhiều request cùng gặp 401 không được gửi cùng refresh token
// (backend xoay vòng token, dùng lại token cũ bị coi là bị đánh cắp và thu hồi mọi phiên).
let refreshing: Promise<boolean> | null = null

function tryRefresh(): Promise<boolean> {
  if (!refreshToken) return Promise.resolve(false)
  refreshing ??= doRefresh().finally(() => {
    refreshing = null
  })
  return refreshing
}

async function doRefresh(): Promise<boolean> {
  try {
    const res = await fetch('/api/auth/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    })
    if (!res.ok) return false
    const body = (await res.json()) as { accessToken: string; refreshToken: string }
    setTokens(body.accessToken, body.refreshToken)
    return true
  } catch {
    return false // lỗi mạng hoặc body không phải JSON: coi như hết phiên (fail-closed)
  }
}

/** Gọi API; gặp 401 thì refresh một lần rồi thử lại, thất bại thì báo hết phiên. */
export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  let res = await send(path, init)
  if (res.status === 401 && accessToken && (await tryRefresh())) res = await send(path, init)
  if (res.status === 401 && accessToken) {
    setTokens(null, null)
    onSessionLost()
  }
  if (!res.ok) {
    const error = (await res.json().catch(() => null)) as ApiError | null
    throw new ApiRequestError(res.status, error ?? { code: 'UNKNOWN', message: 'Lỗi không xác định' })
  }
  return res.status === 204 ? (undefined as T) : ((await res.json()) as T)
}
