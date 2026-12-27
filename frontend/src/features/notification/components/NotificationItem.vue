<script setup lang="ts">
import { formatVnd } from '@/shared/money'
import type { Notification } from '../api'

const props = defineProps<{ notification: Notification }>()
defineEmits<{ read: [] }>()

const interbankPhrases = {
  SENT: 'chuyển liên ngân hàng đến',
  REFUNDED: 'được hoàn tiền từ lệnh chuyển đến',
  RECEIVED: 'nhận liên ngân hàng từ',
}

const phrase = () => {
  const { kind, direction } = props.notification
  if (kind) return interbankPhrases[kind]
  return direction === 'CREDIT' ? 'nhận từ' : 'chuyển đến'
}

const money = (amount: string, currency: string) => (currency === 'VND' ? formatVnd(amount) : `${amount} ${currency}`)
</script>

<template>
  <li>
    <button
      type="button"
      class="border-outline-variant w-full rounded-2xl border p-4 text-left"
      :class="notification.read ? 'bg-white' : 'border-l-secondary bg-secondary-container/40 border-l-4'"
      :data-unread="!notification.read"
      @click="$emit('read')"
    >
      <span class="flex flex-wrap items-start justify-between gap-x-3 gap-y-1">
        <span
          class="font-display text-lg"
          :class="[notification.direction === 'CREDIT' ? 'text-success' : 'text-error', notification.read ? 'font-semibold' : 'font-bold']"
        >
          {{ notification.direction === 'CREDIT' ? '+' : '-' }}{{ money(notification.amount, notification.currency) }}
        </span>
        <span class="text-on-surface-variant flex items-center gap-2 text-xs">
          {{ new Date(notification.occurredAt).toLocaleString('vi-VN') }}
          <template v-if="!notification.read">
            <span class="bg-secondary h-2 w-2 rounded-full" aria-hidden="true"></span>
            <span class="sr-only">Chưa đọc</span>
          </template>
        </span>
      </span>
      <span class="mt-1 block text-sm" :class="{ 'font-medium': !notification.read }">
        TK <span class="font-mono">{{ notification.accountMasked }}</span>
        {{ phrase() }}
        <span class="font-mono">{{ notification.counterpartyMasked }}</span>
      </span>
      <span v-if="notification.balanceAfter !== null" class="block text-sm">Số dư: {{ money(notification.balanceAfter, notification.currency) }}</span>
      <!-- Nội dung do người gửi nhập: chỉ render dạng text, không bao giờ dùng v-html. -->
      <span v-if="notification.note !== null" class="muted block break-words">Nội dung: {{ notification.note }}</span>
    </button>
  </li>
</template>
