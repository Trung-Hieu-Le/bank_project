import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { realtimeConnected } from './signals'
import { createRealtimeSocket } from './socket'

class FakeSocket {
  static all: FakeSocket[] = []
  onopen?: () => void
  onmessage?: (event: { data: string }) => void
  onclose?: (event: { code: number }) => void
  constructor() {
    FakeSocket.all.push(this)
  }
  send() {}
  close() {}
}

const last = () => FakeSocket.all[FakeSocket.all.length - 1]!

/** Đóng kết nối hiện tại rồi trả số mili giây tới lần nối lại. */
async function reconnectDelay(code: number) {
  const before = FakeSocket.all.length
  last().onclose!({ code })
  let waited = 0
  while (FakeSocket.all.length === before) {
    await vi.advanceTimersByTimeAsync(10)
    waited += 10
  }
  return waited
}

describe('realtime socket', () => {
  beforeEach(() => {
    FakeSocket.all = []
    vi.useFakeTimers()
    vi.stubGlobal('WebSocket', FakeSocket)
  })
  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  async function started() {
    const socket = createRealtimeSocket(
      () => {},
      async () => {},
    )
    socket.start()
    await vi.advanceTimersByTimeAsync(0)
    return socket
  }

  it('reports connected only between ready and close', async () => {
    const socket = await started()
    expect(realtimeConnected.value).toBe(false)
    last().onmessage!({ data: '{"type":"ready"}' })
    expect(realtimeConnected.value).toBe(true)
    last().onclose!({ code: 1006 })
    expect(realtimeConnected.value).toBe(false)

    await vi.advanceTimersByTimeAsync(2000)
    last().onmessage!({ data: '{"type":"ready"}' })
    expect(realtimeConnected.value).toBe(true)
    socket.stop()
    expect(realtimeConnected.value).toBe(false)
  })

  it('drops a silent connection and reconnects without waiting for close', async () => {
    const signals: string[] = []
    const socket = createRealtimeSocket(
      (s) => signals.push(s.type),
      async () => {},
    )
    socket.start()
    await vi.advanceTimersByTimeAsync(0)
    last().onmessage!({ data: '{"type":"ready"}' })

    await vi.advanceTimersByTimeAsync(60_000)
    last().onmessage!({ data: '{"type":"ping"}' })
    await vi.advanceTimersByTimeAsync(60_000)
    expect(realtimeConnected.value).toBe(true)
    expect(FakeSocket.all).toHaveLength(1)

    await vi.advanceTimersByTimeAsync(10_000)
    expect(realtimeConnected.value).toBe(false)
    await vi.advanceTimersByTimeAsync(2000)
    expect(FakeSocket.all).toHaveLength(2)
    expect(signals).toEqual(['ready'])
    socket.stop()
  })

  it('adds jitter on top of the growing delay and never exceeds 30 seconds', async () => {
    vi.spyOn(Math, 'random').mockReturnValue(0.999)
    const socket = await started()

    const delays: number[] = []
    for (let i = 0; i < 8; i += 1) delays.push(await reconnectDelay(1006))

    expect(delays[0]).toBeGreaterThan(1000)
    expect(delays[0]).toBeLessThanOrEqual(1200)
    expect(delays[1]).toBeGreaterThan(2000)
    expect(delays[7]).toBeLessThanOrEqual(30_000)
    socket.stop()
  })

  it('spreads reconnects even at the cap', async () => {
    const random = vi.spyOn(Math, 'random').mockReturnValue(0)
    const socket = await started()
    const early = await reconnectDelay(4008)
    random.mockReturnValue(0.999)
    const late = await reconnectDelay(4008)

    expect(early).toBe(25_000)
    expect(late).toBeGreaterThan(29_000)
    expect(late).toBeLessThanOrEqual(30_000)
    socket.stop()
  })
})
