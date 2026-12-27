import { afterEach, describe, expect, it, vi } from 'vitest'
import { useAuthStore } from '@/features/auth/store'
import { setTokens } from '@/shared/http/client'
import { flush, mount, stubFetch } from '@/test/support'
import MainLayout from './MainLayout.vue'

class FakeSocket {
  static instances: FakeSocket[] = []
  sent: string[] = []
  closed = false
  onopen?: () => void
  onmessage?: (e: { data: string }) => void
  onclose?: (e: { code: number }) => void
  constructor(readonly url: string) {
    FakeSocket.instances.push(this)
  }
  send(data: string) {
    this.sent.push(data)
  }
  close() {
    this.closed = true
  }
}

async function setup() {
  FakeSocket.instances = []
  vi.stubGlobal('WebSocket', FakeSocket)
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true })
  setTokens('fake-access', 'fake-refresh')
  const calls = stubFetch(() => [200, { items: [], page: 0, size: 1, hasNext: false, unreadCount: 3 }])
  const view = await mount(MainLayout)
  const auth = useAuthStore()
  auth.isAuthenticated = true
  await flush()
  const badge = () => view.el.querySelector('[data-testid="unread-badge"]')?.textContent?.trim()
  const socket = () => FakeSocket.instances.at(-1)!
  return { view, auth, calls, badge, socket }
}

describe('MainLayout: unread badge over WebSocket', () => {
  afterEach(() => {
    vi.useRealTimers()
    setTokens(null, null)
  })

  it('authenticates in the first message and refreshes on each signal, without polling', async () => {
    const { view, calls, badge, socket } = await setup()
    expect(socket().url).toMatch(/\/ws$/)
    socket().onopen!()
    expect(JSON.parse(socket().sent[0])).toEqual({ type: 'auth', token: 'fake-access' })
    const before = calls.length

    socket().onmessage!({ data: '{"type":"notification"}' })
    await flush()
    expect(calls).toHaveLength(before + 1)
    expect(badge()).toBe('3')

    // Server còn sống thì gửi ping mỗi 30 giây; ping không làm client gọi API.
    for (let i = 0; i < 4; i += 1) {
      vi.advanceTimersByTime(30_000)
      socket().onmessage!({ data: '{"type":"ping"}' })
    }
    await flush()
    expect(calls).toHaveLength(before + 1)
    view.unmount()
    expect(socket().closed).toBe(true)
  })

  it('reconnects with backoff after the server closes', async () => {
    const { view, socket } = await setup()
    socket().onclose!({ code: 4001 })

    // Lần đầu chờ 1000 ms, cộng jitter tới 20%.
    vi.advanceTimersByTime(1200)
    await flush()

    expect(FakeSocket.instances).toHaveLength(2)
    view.unmount()
  })

  it('closes the socket and clears the badge on logout', async () => {
    const { view, auth, badge, socket } = await setup()

    await auth.logout()
    await flush()
    vi.advanceTimersByTime(60_000)
    await flush()

    expect(socket().closed).toBe(true)
    expect(FakeSocket.instances).toHaveLength(1)
    expect(badge()).toBeUndefined()
    view.unmount()
  })

  it('logs out from the header button', async () => {
    const { view, auth } = await setup()

    view.button('Đăng xuất').click()
    await flush()

    expect(auth.isAuthenticated).toBe(false)
    view.unmount()
  })
})
