import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import { rememberPending } from '@/features/transfer/pending'
import { api, getRefreshToken } from '@/shared/http/client'
import { flush, stubFetch } from '@/test/support'
import { useAuthStore } from './store'

describe('auth store: logout', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    sessionStorage.clear()
  })

  function backend() {
    let meCalls = 0
    return stubFetch(({ url }) => {
      if (url === '/api/auth/login') return [200, { accessToken: 'fake-a1', refreshToken: 'fake-r1' }] // guard:allow-secret
      if (url === '/api/auth/refresh') return [200, { accessToken: 'fake-a2', refreshToken: 'fake-r2' }] // guard:allow-secret
      if (url === '/api/me') return ++meCalls === 1 ? [401, { code: 'UNAUTHENTICATED', message: '' }] : [200, {}]
      return [204]
    })
  }

  it('sends the refresh token rotated after login, not the stale one', async () => {
    const calls = backend()
    const auth = useAuthStore()
    await auth.login('0345000000', 'fake-pass-1') // guard:allow-secret
    await api('/me') // 401 -> refresh -> retry

    await auth.logout()

    const logout = calls.find((c) => c.url === '/api/auth/logout')!
    expect(logout.body.refreshToken).toBe('fake-r2') // guard:allow-secret
    expect(auth.isAuthenticated).toBe(false)
  })

  it('waits for an in-flight refresh instead of revoking with the rotated token', async () => {
    let release!: () => void
    const held = new Promise<void>((r) => (release = r))
    let meCalls = 0
    const calls = stubFetch(async ({ url }) => {
      if (url === '/api/auth/login') return [200, { accessToken: 'fake-a1', refreshToken: 'fake-r1' }] // guard:allow-secret
      if (url === '/api/auth/refresh') {
        await held
        return [200, { accessToken: 'fake-a2', refreshToken: 'fake-r2' }] // guard:allow-secret
      }
      if (url === '/api/me') return ++meCalls === 1 ? [401, { code: 'UNAUTHENTICATED', message: '' }] : [200, {}]
      return [204]
    })
    const auth = useAuthStore()
    await auth.login('0345000000', 'fake-pass-1') // guard:allow-secret
    const polling = api('/me').catch(() => {})
    await flush()

    const leaving = auth.logout()
    await flush()
    release()
    await Promise.all([leaving, polling])

    expect(calls.find((c) => c.url === '/api/auth/logout')!.body.refreshToken).toBe('fake-r2') // guard:allow-secret
    expect(getRefreshToken()).toBeNull()
  })

  it('drops pending transfers', async () => {
    backend()
    const auth = useAuthStore()
    await auth.login('0345000000', 'fake-pass-1') // guard:allow-secret
    rememberPending({ sourceAccountId: 'acc-1', destinationAccountNumber: '900000000001', amount: '1000' })

    await auth.logout()

    expect(sessionStorage.length).toBe(0)
  })
})
