<script setup lang="ts">
import { computed, useId } from 'vue'
import type { Account } from '@/features/account/api'
import { formatVnd } from '@/shared/money'
import TextField from '@/shared/ui/TextField.vue'
import type { Bank } from '../api'

const props = defineProps<{
  accounts: Account[]
  banks: Bank[]
  accountName: string
  inquiring: boolean
  inquiryError: string
  inquiryCooldown: number
  canInquire: boolean
  fieldErrors: Record<string, string[]>
  error: string
  cooldown: number
  restored: boolean
  amountOk: boolean
  numberOk: boolean
  canContinue: boolean
}>()
defineEmits<{ inquire: []; continue: [] }>()

const sourceId = defineModel<string>('sourceId', { required: true })
const bankCode = defineModel<string>('bankCode', { required: true })
const accountNumber = defineModel<string>('accountNumber', { required: true })
const amount = defineModel<string>('amount', { required: true })
const note = defineModel<string>('note', { required: true })

const sourceFieldId = useId()
const bankFieldId = useId()

const numberErrors = computed(() =>
  accountNumber.value && !props.numberOk ? ['Cần 6 đến 19 chữ số'] : props.fieldErrors.accountNumber,
)
const amountErrors = computed(() => [
  ...(amount.value && !props.amountOk ? ['Chỉ chữ số, không bắt đầu bằng 0'] : []),
  ...(props.fieldErrors.amount ?? []),
])
</script>

<template>
  <form class="card flex flex-col gap-4" @submit.prevent="$emit('continue')">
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
        data-testid="source"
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
    <div class="field">
      <label :for="bankFieldId">Ngân hàng nhận</label>
      <select
        :id="bankFieldId"
        v-model="bankCode"
        class="input"
        data-testid="bank"
        :aria-invalid="fieldErrors.bankCode ? true : undefined"
        :aria-describedby="fieldErrors.bankCode ? `${bankFieldId}-error` : undefined"
      >
        <option value="" disabled>Chọn ngân hàng</option>
        <option v-for="b in banks" :key="b.code" :value="b.code">{{ b.name }} ({{ b.code }})</option>
      </select>
      <div v-if="fieldErrors.bankCode" :id="`${bankFieldId}-error`" role="alert">
        <span v-for="m in fieldErrors.bankCode" :key="m" class="field-error block">{{ m }}</span>
      </div>
    </div>
    <div class="flex flex-col gap-2">
      <TextField
        v-model="accountNumber"
        label="Số tài khoản nhận (6–19 chữ số)"
        :errors="numberErrors"
        class="font-mono"
        inputmode="numeric"
        maxlength="19"
        autocomplete="off"
        @blur="$emit('inquire')"
      />
      <button type="button" class="btn btn-outline self-start" :disabled="!canInquire" @click="$emit('inquire')">
        {{ inquiring ? 'Đang kiểm tra…' : inquiryCooldown > 0 ? `Chờ ${inquiryCooldown}s` : 'Kiểm tra người nhận' }}
      </button>
      <p v-if="accountName" class="text-success text-sm font-semibold break-words" role="status">Người nhận: {{ accountName }}</p>
      <p v-if="inquiryError" class="alert-error" role="alert">{{ inquiryError }}</p>
    </div>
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
    <button class="btn btn-primary" :disabled="!canContinue">{{ cooldown > 0 ? `Chờ ${cooldown}s` : 'Tiếp tục' }}</button>
  </form>
</template>
