<script setup lang="ts">
import { formatVnd } from '@/shared/money'
import type { Account } from '../api'

defineProps<{
  account: Account
  /** Số đầy đủ khi người dùng đang cho hiện; view giữ, component không lưu. */
  fullNumber?: string
  error?: string
  toggleDisabled: boolean
}>()
defineEmits<{ toggleNumber: [] }>()
</script>

<template>
  <li class="card">
    <div class="flex items-start justify-between gap-3">
      <span class="font-mono text-base tracking-wide break-all">{{ fullNumber ?? account.accountNumberMasked }}</span>
      <span class="badge" :class="account.status === 'ACTIVE' ? 'bg-success-container text-on-success-container' : 'bg-surface-low'">
        {{ account.status }}
      </span>
    </div>
    <button
      type="button"
      class="link mt-1 text-xs disabled:opacity-50"
      :disabled="toggleDisabled"
      :aria-pressed="!!fullNumber"
      @click="$emit('toggleNumber')"
    >
      {{ fullNumber ? 'Ẩn số tài khoản' : 'Hiện đầy đủ số tài khoản' }}
    </button>
    <p v-if="error" class="field-error" role="alert">{{ error }}</p>
    <p class="text-on-surface-variant mt-4 text-xs font-semibold">Số dư hiện tại</p>
    <p class="font-display text-2xl font-bold break-words">{{ formatVnd(account.balance) }}</p>
    <div class="border-outline-variant mt-4 flex justify-between gap-4 border-t pt-3">
      <RouterLink class="link" :to="{ path: '/transfer', query: { from: account.accountId } }">Chuyển tiền →</RouterLink>
      <RouterLink class="link" :to="`/history/${account.accountId}`">Lịch sử</RouterLink>
    </div>
  </li>
</template>
