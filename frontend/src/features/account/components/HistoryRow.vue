<script setup lang="ts">
import { computed } from 'vue'
import { formatVnd } from '@/shared/money'
import AppIcon from '@/shared/ui/AppIcon.vue'
import type { HistoryItem } from '../api'

const props = defineProps<{ item: HistoryItem }>()
const isCredit = computed(() => props.item.direction === 'CREDIT')
const interbank = computed(() => props.item.type === 'INTERBANK')
const refund = computed(() => props.item.postingKind === 'REVERSAL')
// Tiền đến từ ngân hàng khác không có số người gửi, không có lệnh của mình để xem chi tiết.
const inbound = computed(() => interbank.value && isCredit.value && !refund.value)

const label = computed(() => {
  if (refund.value) return 'Hoàn tiền lệnh chuyển tới'
  if (interbank.value) return isCredit.value ? 'Nhận liên ngân hàng từ' : 'Chuyển liên ngân hàng tới'
  return isCredit.value ? 'Nhận từ' : 'Chuyển tới'
})
// Dòng đến: counterpartyMasked đã là mã ngân hàng, không lặp lại.
const counterparty = computed(() => {
  const { bankCode, counterpartyMasked } = props.item
  return bankCode && bankCode !== counterpartyMasked ? `${bankCode} ${counterpartyMasked}` : counterpartyMasked
})
const badge = computed(() => {
  if (refund.value) return null
  if (props.item.status === 'PENDING') return { text: 'Đang xử lý', css: 'bg-gold-container text-on-gold' }
  if (props.item.status === 'FAILED') return { text: 'Không thành công', css: 'bg-error-container text-on-error-container' }
  return null
})
</script>

<template>
  <li class="flex items-center gap-3 py-3">
    <span
      class="hidden h-10 w-10 shrink-0 items-center justify-center rounded-full sm:flex"
      :class="isCredit ? 'bg-success-container text-on-success-container' : 'bg-surface-low'"
    >
      <AppIcon :name="isCredit ? 'in' : 'out'" />
    </span>
    <div class="min-w-0 flex-1">
      <div class="text-sm font-semibold">
        {{ label }} <span class="font-mono">{{ counterparty }}</span>
        <span v-if="badge" class="badge ml-1" :class="badge.css">{{ badge.text }}</span>
      </div>
      <div class="text-on-surface-variant text-xs">{{ new Date(item.completedAt).toLocaleString('vi-VN') }}</div>
      <div class="text-on-surface-variant font-mono text-xs break-all">{{ item.transferRef }}</div>
      <RouterLink v-if="interbank && !inbound" class="link text-xs" :to="`/interbank/${item.transferRef}`">Xem lệnh</RouterLink>
    </div>
    <div :class="isCredit ? 'text-success' : 'text-error'" class="font-display text-right font-semibold whitespace-nowrap">
      {{ isCredit ? '+' : '-' }}{{ formatVnd(item.amount) }}
    </div>
  </li>
</template>
