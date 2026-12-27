<script setup lang="ts">
import { onMounted, ref } from 'vue'
import type { Transfer } from '../api'
import { formatVnd } from '@/shared/money'

defineProps<{ transfer: Transfer; resent: boolean }>()
defineEmits<{ reset: [] }>()

// Đưa focus tới tiêu đề để trình đọc màn hình đọc được kết quả.
const title = ref<HTMLElement | null>(null)
onMounted(() => title.value?.focus())
</script>

<template>
  <div class="card">
    <h2 ref="title" tabindex="-1" class="badge bg-success-container text-on-success-container">Chuyển tiền thành công</h2>
    <p class="font-display mt-3 text-3xl font-bold break-words">
      <span class="sr-only">Số tiền:</span>{{ formatVnd(transfer.amount) }}</p>
    <dl class="border-outline-variant mt-4 grid grid-cols-[8rem_minmax(0,1fr)] gap-2 border-t pt-4 text-sm">
      <dt class="text-on-surface-variant">Mã tham chiếu</dt><dd class="font-mono break-all">{{ transfer.transferRef }}</dd>
      <dt class="text-on-surface-variant">Tới</dt><dd class="font-mono">{{ transfer.destinationAccountMasked }}</dd>
    </dl>
    <p v-if="resent" class="alert-warning mt-3">
      Lệnh này được gửi lại từ lần trước (tạo lúc {{ new Date(transfer.createdAt).toLocaleString('vi-VN') }}): không phát sinh giao dịch thứ hai.
    </p>
    <div class="mt-5 flex flex-wrap items-center gap-4">
      <button type="button" class="btn btn-primary" @click="$emit('reset')">Chuyển tiếp</button>
      <RouterLink class="link" to="/">Về tổng quan</RouterLink>
    </div>
  </div>
</template>
