<script setup lang="ts">
import { computed, useId } from 'vue'
import type { Account } from '@/features/account/api'
import { formatVnd } from '@/shared/money'
import TextField from '@/shared/ui/TextField.vue'

const props = defineProps<{
  accounts: Account[]
  fieldErrors: Record<string, string[]>
  error: string
  cooldown: number
  busy: boolean
  restored: boolean
  amountOk: boolean
  destinationOk: boolean
  canSubmit: boolean
}>()
defineEmits<{ submit: [] }>()

const sourceId = defineModel<string>('sourceId', { required: true })
const destination = defineModel<string>('destination', { required: true })
const amount = defineModel<string>('amount', { required: true })
const note = defineModel<string>('note', { required: true })

const sourceFieldId = useId()

// Lỗi kiểm tra ở client (chỉ để hướng dẫn) được ưu tiên hoặc ghép với lỗi từ server.
const destinationErrors = computed(() =>
  destination.value && !props.destinationOk ? ['Cần đúng 12 chữ số'] : props.fieldErrors.destinationAccountNumber,
)
const amountErrors = computed(() => [
  ...(amount.value && !props.amountOk ? ['Chỉ chữ số, không bắt đầu bằng 0'] : []),
  ...(props.fieldErrors.amount ?? []),
])
</script>

<template>
  <form class="card flex flex-col gap-4" @submit.prevent="$emit('submit')">
    <p v-if="accounts.length === 0" class="alert-warning">Bạn chưa có tài khoản đang hoạt động để chuyển tiền.</p>
    <p v-if="restored" class="alert-warning" role="status">
      Lệnh trước chưa rõ kết quả nên được điền lại. Hãy <RouterLink class="link" :to="`/history/${sourceId}`">kiểm tra lịch sử</RouterLink> trước khi gửi lại.
    </p>
    <div class="field">
      <label :for="sourceFieldId">Từ tài khoản</label>
      <select
        :id="sourceFieldId"
        v-model="sourceId"
        class="input"
        :aria-invalid="fieldErrors.sourceAccountId ? true : undefined"
        :aria-describedby="fieldErrors.sourceAccountId ? `${sourceFieldId}-error` : undefined"
      >
        <option v-for="a in accounts" :key="a.accountId" :value="a.accountId">
          {{ a.accountNumberMasked }} · {{ formatVnd(a.balance) }}
        </option>
      </select>
      <div v-if="fieldErrors.sourceAccountId" :id="`${sourceFieldId}-error`" role="alert">
        <span v-for="m in fieldErrors.sourceAccountId" :key="m" class="field-error block">{{ m }}</span>
      </div>
    </div>
    <TextField
      v-model="destination"
      label="Số tài khoản nhận (12 chữ số)"
      :errors="destinationErrors"
      class="font-mono"
      inputmode="numeric"
      maxlength="12"
      autocomplete="off"
    />
    <TextField
      v-model="amount"
      label="Số tiền (VND)"
      :errors="amountErrors"
      class="font-display text-2xl font-bold"
      inputmode="numeric"
      maxlength="15"
      autocomplete="off"
    >
      <span v-if="amountOk" class="muted font-normal">{{ formatVnd(amount) }}</span>
    </TextField>
    <TextField v-model="note" label="Ghi chú (tùy chọn)" :errors="fieldErrors.note" maxlength="140" />
    <p v-if="error" class="alert-error" role="alert">{{ error }}<template v-if="cooldown > 0"> ({{ cooldown }}s)</template></p>
    <button class="btn btn-primary" :disabled="!canSubmit">
      {{ busy ? 'Đang gửi…' : cooldown > 0 ? `Chờ ${cooldown}s` : 'Chuyển tiền' }}
    </button>
  </form>
</template>
