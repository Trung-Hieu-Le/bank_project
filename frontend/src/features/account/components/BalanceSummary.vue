<script setup lang="ts">
import AppIcon from '@/shared/ui/AppIcon.vue'

/** total và accountCount là null khi chưa tải xong hoặc tải lỗi. */
defineProps<{ displayName: string | null; total: string | null; accountCount: number | null }>()
</script>

<template>
  <div class="bg-primary flex flex-col gap-4 rounded-2xl p-5 text-white sm:p-8 lg:flex-row lg:items-center lg:justify-between">
    <div class="min-w-0">
      <h1 class="text-on-primary-container text-sm font-semibold">
        Tổng quan<template v-if="displayName !== null"> · Xin chào, {{ displayName }}</template>
      </h1>
      <p class="font-display mt-2 text-3xl font-bold tracking-tight break-words sm:text-4xl">{{ total ?? '—' }}</p>
      <p class="text-on-primary-container mt-1 text-sm">
        Tổng số dư<template v-if="accountCount !== null"> ({{ accountCount }} tài khoản đang hoạt động)</template>
      </p>
    </div>
    <div class="flex flex-wrap gap-2">
      <RouterLink class="btn text-primary bg-white" to="/transfer"><AppIcon name="send" />Chuyển tiền</RouterLink>
      <RouterLink class="btn border border-white/30 bg-white/10" to="/accounts/open"><AppIcon name="addCard" />Mở tài khoản</RouterLink>
    </div>
  </div>
</template>
