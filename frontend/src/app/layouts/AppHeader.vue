<script setup lang="ts">
import AppIcon from '@/shared/ui/AppIcon.vue'
import { navLinks } from './navLinks'

defineProps<{ unreadCount: number }>()
defineEmits<{ logout: [] }>()
</script>

<template>
  <header class="border-outline-variant sticky top-0 z-10 border-b bg-white">
    <div class="mx-auto flex max-w-[1120px] items-center justify-between gap-3 px-4 py-3 sm:px-6">
      <RouterLink to="/" class="font-display text-primary flex items-center gap-2 text-lg font-bold">
        <span class="bg-primary flex h-9 w-9 items-center justify-center rounded-xl text-white"><AppIcon name="bank" /></span>
        VND Bank
      </RouterLink>
      <nav class="bg-surface-low hidden gap-1 rounded-full p-1 md:flex" aria-label="Điều hướng chính">
        <RouterLink
          v-for="l in navLinks"
          :key="l.to"
          :to="l.to"
          class="text-on-surface-variant rounded-full border border-transparent px-4 py-1.5 text-sm font-semibold"
          exact-active-class="!border-outline-variant !text-primary bg-white"
        >
          {{ l.label }}
        </RouterLink>
      </nav>
      <div class="flex items-center gap-2">
        <RouterLink
          to="/notifications"
          class="bg-surface-low relative flex h-10 w-10 items-center justify-center rounded-full"
          :aria-label="unreadCount > 0 ? `Thông báo, ${unreadCount} chưa đọc` : 'Thông báo'"
        >
          <AppIcon name="bell" />
          <span
            v-if="unreadCount > 0"
            data-testid="unread-badge"
            class="bg-error absolute -top-1 -right-1 min-w-5 rounded-full px-1 text-center text-xs font-semibold text-white"
          >
            {{ unreadCount > 99 ? '99+' : unreadCount }}
          </span>
        </RouterLink>
        <button type="button" class="btn btn-outline h-10 px-3 sm:px-4" aria-label="Đăng xuất" @click="$emit('logout')">
          <AppIcon name="logout" />
          <span class="hidden sm:inline">Đăng xuất</span>
        </button>
      </div>
    </div>
  </header>
</template>
