<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { accountApi } from '@/features/account/api'
import { interbankApi, type Bank } from '@/features/interbank/api'
import InterbankTransferView from '@/features/interbank/views/InterbankTransferView.vue'
import { ApiRequestError } from '@/shared/types/api'
import { interbankPending, internalPending, sending } from '../pending'
import TransferView from './TransferView.vue'

// Chỉ xét lệnh treo của người đang đăng nhập.
const ownedIds = accountApi.list().then(
  (accounts) => accounts.map((a) => a.accountId),
  () => [] as string[],
)
const touched = ref(false) // đã thao tác trên form nội bộ thì không tự đổi form nữa
const mode = ref<'internal' | 'interbank'>('internal')
const banks = ref<Bank[]>([])
const failed = ref(false)

async function loadBanks() {
  failed.value = false
  try {
    banks.value = await interbankApi.banks()
    const ids = await ownedIds
    // Đang gửi thì mở đúng loại đang gửi; không thì loại có lệnh treo mới nhất.
    const wanted = sending.value ?? (interbankPending.newestAt(ids) > internalPending.newestAt(ids) ? 'interbank' : 'internal')
    if (!touched.value && banks.value.length && wanted === 'interbank') mode.value = 'interbank'
  } catch (e) {
    // 404: tính năng tắt, ẩn lựa chọn.
    failed.value = !(e instanceof ApiRequestError && e.status === 404)
  }
}
onMounted(loadBanks)

const modes = [
  { value: 'internal', label: 'Nội bộ' },
  { value: 'interbank', label: 'Liên ngân hàng' },
] as const
</script>

<template>
  <div>
    <div v-if="banks.length" class="mx-auto mb-4 max-w-xl">
      <div class="bg-surface-low inline-flex gap-1 rounded-full p-1" role="group" aria-label="Loại chuyển tiền">
        <button
          v-for="m in modes"
          :key="m.value"
          type="button"
          class="rounded-full border px-4 py-1.5 text-sm font-semibold"
          :class="mode === m.value ? 'border-outline-variant text-primary bg-white' : 'text-on-surface-variant border-transparent'"
          :aria-pressed="mode === m.value"
          :disabled="!!sending"
          @click="mode = m.value"
        >
          {{ m.label }}
        </button>
      </div>
    </div>
    <p v-else-if="failed" class="alert-warning mx-auto mb-4 max-w-xl" role="status">
      Chưa tải được chuyển liên ngân hàng.
      <button type="button" class="link" @click="loadBanks">Thử lại</button>
    </p>
    <InterbankTransferView v-if="mode === 'interbank'" :banks="banks" />
    <div v-else @input.capture="touched = true" @change.capture="touched = true" @submit.capture="touched = true">
      <TransferView />
    </div>
  </div>
</template>
