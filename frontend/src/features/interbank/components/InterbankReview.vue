<script setup lang="ts">
import { onMounted, ref } from 'vue'
import type { InterbankPendingBody } from '@/features/transfer/pending'
import { formatVnd } from '@/shared/money'

defineProps<{
  body: InterbankPendingBody
  bankName: string
  accountName: string
  sourceMasked: string
  error: string
  cooldown: number
  busy: boolean
}>()
defineEmits<{ confirm: []; back: [] }>()

const title = ref<HTMLElement | null>(null)
onMounted(() => title.value?.focus())
</script>

<template>
  <form class="card flex flex-col gap-4" @submit.prevent="$emit('confirm')">
    <h2 ref="title" tabindex="-1" class="font-display text-lg font-semibold">Kiểm tra lại lệnh chuyển</h2>
    <p class="font-display text-3xl font-bold break-words"><span class="sr-only">Số tiền:</span>{{ formatVnd(body.amount) }}</p>
    <dl class="border-outline-variant grid grid-cols-[8rem_minmax(0,1fr)] gap-2 border-t pt-4 text-sm">
      <dt class="text-on-surface-variant">Từ tài khoản</dt><dd class="font-mono">{{ sourceMasked }}</dd>
      <dt class="text-on-surface-variant">Ngân hàng nhận</dt><dd>{{ bankName }}</dd>
      <dt class="text-on-surface-variant">Số tài khoản</dt><dd class="font-mono break-all">{{ body.accountNumber }}</dd>
      <dt class="text-on-surface-variant">Người nhận</dt><dd class="break-words">{{ accountName || 'Chưa tra được tên' }}</dd>
      <template v-if="body.note"><dt class="text-on-surface-variant">Ghi chú</dt><dd class="break-words">{{ body.note }}</dd></template>
    </dl>
    <p v-if="error" class="alert-error" role="alert">{{ error }}<template v-if="cooldown > 0"> ({{ cooldown }}s)</template></p>
    <div class="flex flex-wrap items-center gap-3">
      <button class="btn btn-primary" :disabled="busy || cooldown > 0">
        {{ busy ? 'Đang gửi…' : cooldown > 0 ? `Chờ ${cooldown}s` : 'Xác nhận chuyển' }}
      </button>
      <button type="button" class="btn btn-outline" :disabled="busy" @click="$emit('back')">Quay lại</button>
    </div>
  </form>
</template>
