<script setup lang="ts">
import type { Transfer } from '../api'
import { formatVnd } from '@/shared/money'

defineProps<{
  transfer: Pick<Transfer, 'amount' | 'destinationAccountMasked' | 'otp'>
  error: string
  cooldown: number
  busy: boolean
  resent: boolean
  /** Không truyền khi server không trả hạn OTP (liên ngân hàng). */
  secondsLeft?: number
  canConfirm: boolean
}>()
defineEmits<{ confirm: []; abandon: [] }>()

// OTP do view giữ và tự xóa sau khi dùng; component không lưu lại.
const otp = defineModel<string>('otp', { required: true })
</script>

<template>
  <form class="card flex flex-col gap-4" @submit.prevent="$emit('confirm')">
    <h2 class="font-display text-lg font-semibold">Xác thực mã OTP</h2>
    <p class="text-sm">
      Xác nhận chuyển <b>{{ formatVnd(transfer.amount) }}</b> tới <span class="font-mono">{{ transfer.destinationAccountMasked }}</span>. Nhập mã OTP gồm 6 chữ số.
    </p>
    <p v-if="transfer.otp" class="alert-warning">OTP demo: <span class="font-mono font-semibold">{{ transfer.otp }}</span></p>
    <p v-if="resent && !transfer.otp" class="alert-warning">
      Đây là lệnh đã gửi trước đó, mã OTP không được hiển thị lại. Lệnh này chưa trừ tiền và sẽ tự hết hạn.
      <button type="button" class="link" :disabled="busy" @click="$emit('abandon')">Bỏ và tạo lệnh mới</button>
    </p>
    <input
      v-model="otp"
      class="input text-center font-mono text-2xl tracking-[0.5em]"
      aria-label="Mã OTP"
      inputmode="numeric"
      maxlength="6"
      autocomplete="one-time-code"
      :disabled="cooldown > 0"
    />
    <p v-if="secondsLeft !== undefined" class="muted text-center">{{ secondsLeft > 0 ? `OTP hết hạn sau ${secondsLeft}s` : 'OTP có thể đã hết hạn' }}</p>
    <p v-if="error" class="alert-error" role="alert">{{ error }}<template v-if="cooldown > 0"> — thử lại sau {{ cooldown }}s</template></p>
    <button class="btn btn-primary" :disabled="!canConfirm">{{ busy ? 'Đang xác nhận…' : 'Xác nhận' }}</button>
  </form>
</template>
