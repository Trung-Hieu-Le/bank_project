import { onUnmounted, watch, type Ref } from 'vue'
import { realtimeConnected, subscribeSignals } from '@/shared/realtime/signals'
import { ApiRequestError } from '@/shared/types/api'
import { interbankApi, type InterbankOrder } from './api'

// Chỉ dùng khi mất kết nối realtime (hoặc đọc lỗi): nhanh lúc đầu, rồi giãn dần tới 30 giây.
const DELAYS_MS = [3000, 3000, 5000, 5000, 10_000, 15_000, 30_000]

/** Cập nhật `order` khi còn PENDING: theo tín hiệu; chỉ hỏi định kỳ khi mất kết nối. Dừng khi rời màn hình. */
export function useOrderPolling(order: Ref<InterbankOrder | null>) {
  let timer: ReturnType<typeof setTimeout> | undefined
  let attempt = 0
  let inFlight = false
  let again = false
  let stopped = false
  let failed = false

  const pendingRef = () => (order.value?.status === 'PENDING' ? order.value.transferRef : null)

  function schedule() {
    clearTimeout(timer)
    if (stopped || !pendingRef() || (realtimeConnected.value && !failed)) return
    timer = setTimeout(() => void refresh(), DELAYS_MS[Math.min(attempt++, DELAYS_MS.length - 1)])
  }

  async function refresh() {
    const ref = pendingRef()
    if (!ref || stopped) return
    if (inFlight) {
      again = true // tín hiệu tới giữa chừng: phản hồi đang chờ có thể đã cũ
      return
    }
    clearTimeout(timer)
    inFlight = true
    let gone = false
    try {
      const latest = await interbankApi.get(ref)
      failed = false
      if (!stopped && pendingRef() === ref) order.value = latest
    } catch (e) {
      gone = e instanceof ApiRequestError && e.status === 404
      failed = true
    } finally {
      inFlight = false
    }
    if (again) {
      again = false
      await refresh()
    } else if (!gone) {
      schedule()
    }
  }

  watch(
    pendingRef,
    () => {
      attempt = 0
      failed = false
      // Tín hiệu có thể đã tới trước khi biết mã lệnh (đang tạo hoặc đang tải): đọc một lần.
      if (realtimeConnected.value) void refresh()
      else schedule()
    },
    { immediate: true },
  )

  watch(realtimeConnected, (connected) => {
    // Nối lại: tín hiệu 'ready' đọc một lần; ở đây chỉ bỏ lịch hỏi đang chờ.
    if (connected) clearTimeout(timer)
    else {
      attempt = 0
      schedule()
    }
  })

  const unsubscribe = subscribeSignals((signal) => {
    // 'ready' = vừa nối lại: tín hiệu trong lúc mất kết nối đã mất.
    if (signal.type === 'ready' || (signal.type === 'interbank' && signal.ref === pendingRef())) void refresh()
  })

  onUnmounted(() => {
    stopped = true
    clearTimeout(timer)
    unsubscribe()
  })
}
