<script setup lang="ts">
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/features/auth/store'
import { useNotificationStore } from '@/features/notification/store'
import { useUnreadRealtime } from '@/features/notification/useUnreadRealtime'
import AppHeader from './AppHeader.vue'
import BottomNav from './BottomNav.vue'

const auth = useAuthStore()
const router = useRouter()
const notifications = useNotificationStore()
useUnreadRealtime()

async function logout() {
  await auth.logout()
  await router.push('/login')
}
</script>

<template>
  <div class="min-h-screen">
    <AppHeader :unread-count="notifications.unreadCount" @logout="logout" />
    <main class="mx-auto max-w-[1120px] px-4 py-6 pb-24 sm:px-6 md:pb-10"><RouterView /></main>
    <BottomNav />
  </div>
</template>
