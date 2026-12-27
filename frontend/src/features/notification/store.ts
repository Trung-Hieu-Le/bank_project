import { defineStore } from 'pinia'
import { ref } from 'vue'
import { notificationApi } from './api'

export const useNotificationStore = defineStore('notification', () => {
  const unreadCount = ref(0)
  // Mỗi lần số được ghi lại thì tăng: phản hồi cũ (kể cả của phiên đã đăng xuất) không được ghi đè số mới.
  let version = 0

  function setUnread(count: number) {
    version += 1
    unreadCount.value = count
  }

  async function refresh() {
    const started = ++version
    try {
      const page = await notificationApi.list(0, 1)
      if (started === version) unreadCount.value = page.unreadCount
    } catch {
      // Badge chỉ là thông tin phụ: giữ số cũ, lần hỏi sau thử lại. Hết phiên do api() xử lý.
    }
  }

  return { unreadCount, setUnread, refresh }
})
