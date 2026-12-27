import { defineStore } from 'pinia'
import { ref } from 'vue'
import { clearPending } from '@/features/transfer/pending'
import { getRefreshToken, onSessionExpired, setTokens, settleRefresh } from '@/shared/http/client'
import { authApi } from './api'

export const useAuthStore = defineStore('auth', () => {
  const isAuthenticated = ref(false)

  onSessionExpired(() => {
    isAuthenticated.value = false
    window.location.assign('/login')
  })

  async function login(phone: string, password: string) {
    const t = await authApi.login(phone, password)
    setTokens(t.accessToken, t.refreshToken)
    isAuthenticated.value = true
  }

  async function logout() {
    // Gửi token đã bị xoay vòng sẽ bị coi là đánh cắp và thu hồi mọi phiên.
    await settleRefresh()
    const rt = getRefreshToken()
    setTokens(null, null)
    clearPending()
    isAuthenticated.value = false
    if (rt) await authApi.logout(rt).catch(() => {})
  }

  return { isAuthenticated, login, logout }
})
