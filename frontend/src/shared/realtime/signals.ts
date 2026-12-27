import { ref } from 'vue'
import type { Signal } from './socket'

/** `true` từ khi server báo `ready` tới khi socket đóng; màn hình chỉ hỏi định kỳ khi giá trị này là `false`. */
export const realtimeConnected = ref(false)

// Một socket duy nhất do MainLayout giữ; màn hình nào cần tín hiệu thì đăng ký ở đây.
const listeners = new Set<(s: Signal) => void>()

export function publishSignal(signal: Signal) {
  listeners.forEach((l) => l(signal))
}

/** Trả về hàm hủy đăng ký. */
export function subscribeSignals(listener: (s: Signal) => void): () => void {
  listeners.add(listener)
  return () => void listeners.delete(listener)
}
