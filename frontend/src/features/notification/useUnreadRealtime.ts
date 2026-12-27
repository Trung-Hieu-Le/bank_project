import { onMounted, onUnmounted, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useAuthStore } from '@/features/auth/store'
import { publishSignal } from '@/shared/realtime/signals'
import { createRealtimeSocket } from '@/shared/realtime/socket'
import { useNotificationStore } from './store'

/** Cập nhật badge khi server báo có thay đổi, khi nối (lại) xong và khi đổi route. */
export function useUnreadRealtime() {
  const auth = useAuthStore()
  const store = useNotificationStore()
  const route = useRoute()
  const socket = createRealtimeSocket(
    (signal) => {
      publishSignal(signal)
      if (signal.type === 'ready' || signal.type === 'notification') void store.refresh()
    },
    () => store.refresh(),
  )

  function sync() {
    if (auth.isAuthenticated) {
      socket.start()
    } else {
      socket.stop()
      store.setUnread(0)
    }
  }

  watch(() => auth.isAuthenticated, sync)
  watch(
    () => route.path,
    () => {
      if (auth.isAuthenticated) void store.refresh()
    },
  )
  onMounted(sync)
  onUnmounted(socket.stop)
}
