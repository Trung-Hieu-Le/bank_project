<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { messageFor } from '@/shared/errors'
import { formatVnd } from '@/shared/money'
import type { InterbankOrder } from '../api'

const props = defineProps<{ order: InterbankOrder; bankName?: string }>()

const statuses = {
  PENDING_OTP: { label: 'Chờ xác thực OTP', css: 'bg-gold-container text-on-gold' },
  PENDING: { label: 'Đang xử lý', css: 'bg-gold-container text-on-gold' },
  COMPLETED: { label: 'Chuyển tiền thành công', css: 'bg-success-container text-on-success-container' },
  FAILED: { label: 'Chuyển tiền không thành công', css: 'bg-error-container text-on-error-container' },
}
const status = computed(() => statuses[props.order.status])

// Đưa focus tới tiêu đề để trình đọc màn hình đọc được kết quả.
const title = ref<HTMLElement | null>(null)
onMounted(() => title.value?.focus())
</script>

<template>
  <div class="card">
    <div role="status">
      <h2 ref="title" tabindex="-1" class="badge" :class="status.css">{{ status.label }}</h2>
    </div>
    <p class="font-display mt-3 text-3xl font-bold break-words">
      <span class="sr-only">Số tiền:</span>{{ formatVnd(order.amount) }}</p>
    <p v-if="order.status === 'PENDING'" class="alert-warning mt-3">
      Lệnh đang được ngân hàng nhận xử lý, tiền đã tạm trừ. Trạng thái tự cập nhật, bạn có thể rời trang và xem lại trong lịch sử.
    </p>
    <p v-if="order.status === 'PENDING_OTP'" class="alert-warning mt-3">Lệnh chưa được xác nhận, chưa trừ tiền và sẽ tự hết hạn.</p>
    <p v-if="order.status === 'FAILED'" class="alert-error mt-3">{{ messageFor(order.errorCode ?? '') }}</p>
    <dl class="border-outline-variant mt-4 grid grid-cols-[8rem_minmax(0,1fr)] gap-2 border-t pt-4 text-sm">
      <dt class="text-on-surface-variant">Mã tham chiếu</dt><dd class="font-mono break-all">{{ order.transferRef }}</dd>
      <dt class="text-on-surface-variant">Ngân hàng nhận</dt><dd>{{ bankName ?? order.bankCode }}</dd>
      <dt class="text-on-surface-variant">Tới</dt><dd class="font-mono">{{ order.accountNumber }}</dd>
      <template v-if="order.accountName"><dt class="text-on-surface-variant">Người nhận</dt><dd class="break-words">{{ order.accountName }}</dd></template>
      <template v-if="order.note"><dt class="text-on-surface-variant">Ghi chú</dt><dd class="break-words">{{ order.note }}</dd></template>
      <dt class="text-on-surface-variant">Tạo lúc</dt><dd>{{ new Date(order.createdAt).toLocaleString('vi-VN') }}</dd>
      <template v-if="order.status === 'COMPLETED' && order.completedAt">
        <dt class="text-on-surface-variant">Hoàn tất lúc</dt><dd>{{ new Date(order.completedAt).toLocaleString('vi-VN') }}</dd>
      </template>
    </dl>
    <slot />
  </div>
</template>
