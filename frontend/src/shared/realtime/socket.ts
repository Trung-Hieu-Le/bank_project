import { getAccessToken } from '@/shared/http/client'
import { realtimeConnected } from './signals'

export interface Signal {
  type: 'ready' | 'notification' | 'interbank'
  ref?: string
}

const TOO_MANY_CONNECTIONS = 4008
const MAX_DELAY_MS = 30_000
const JITTER = 0.2
// Server gửi ping mỗi 30 giây; im lặng quá lâu nghĩa là kết nối đã chết mà trình duyệt chưa báo `close`.
const STALE_MS = 70_000
// Trần trước khi cộng nhiễu, để sau nhiễu vẫn không quá 30 giây mà các tab không nối lại cùng lúc.
const MAX_BASE_MS = MAX_DELAY_MS / (1 + JITTER)

/**
 * Một kết nối WebSocket tự nối lại (giãn dần 1–30 giây). Server chỉ gửi tín hiệu "có thay đổi"; dữ liệu
 * đọc lại bằng REST. `beforeConnect` gọi một API để access token hết hạn được làm mới trước khi nối.
 */
export function createRealtimeSocket(onSignal: (s: Signal) => void, beforeConnect: () => Promise<unknown>) {
  let socket: WebSocket | undefined
  let retry: ReturnType<typeof setTimeout> | undefined
  let watchdog: ReturnType<typeof setTimeout> | undefined
  let attempts = 0
  let generation = 0

  async function open(current: number) {
    await beforeConnect()
    const token = getAccessToken()
    if (current !== generation) return
    const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws'
    const ws = new WebSocket(`${scheme}://${window.location.host}/ws`)
    socket = ws

    function lost(code: number) {
      clearTimeout(watchdog)
      ws.onmessage = null
      ws.onclose = null
      if (current !== generation) return
      realtimeConnected.value = false
      const base = code === TOO_MANY_CONNECTIONS ? MAX_BASE_MS : Math.min(MAX_BASE_MS, 1000 * 2 ** attempts)
      const delay = base * (1 + JITTER * Math.random())
      attempts += 1
      retry = setTimeout(() => void open(current), delay)
    }
    function watch() {
      clearTimeout(watchdog)
      watchdog = setTimeout(() => {
        // Không chờ `close`: với kết nối nửa hở nó có thể không bao giờ đến.
        lost(1006)
        ws.close()
      }, STALE_MS)
    }

    watch()
    ws.onopen = () => ws.send(JSON.stringify({ type: 'auth', token }))
    ws.onmessage = (event) => {
      watch()
      let signal: Signal | { type: 'ping' }
      try {
        signal = JSON.parse(String(event.data)) as Signal | { type: 'ping' }
      } catch {
        return
      }
      if (signal.type === 'ping') return
      if (signal.type === 'ready') {
        attempts = 0
        realtimeConnected.value = true
      }
      onSignal(signal)
    }
    ws.onclose = (event) => lost(event.code)
  }

  function stop() {
    generation += 1
    attempts = 0
    realtimeConnected.value = false
    clearTimeout(retry)
    clearTimeout(watchdog)
    socket?.close()
    socket = undefined
  }

  function start() {
    stop()
    void open(generation)
  }

  return { start, stop }
}
