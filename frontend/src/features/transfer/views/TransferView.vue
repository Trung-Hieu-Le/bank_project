<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { accountApi, type Account } from '@/features/account/api'
import { fieldErrorsOf } from '@/shared/errors'
import { ApiRequestError } from '@/shared/types/api'
import { transferApi, type CreateTransferBody, type Transfer } from '../api'
import TransferForm from '../components/TransferForm.vue'
import TransferOtp from '../components/TransferOtp.vue'
import TransferResult from '../components/TransferResult.vue'
import { ALREADY_HANDLED, describeError, isDefinitiveRejection, isUnknownOutcome } from '../messages'
import { internalPending, sending } from '../pending'

const UNKNOWN_OUTCOME = 'Chưa rõ kết quả, kiểm tra lịch sử trước khi gửi lại'

const route = useRoute()
const accounts = ref<Account[]>([])
const sourceId = ref('')
const destination = ref('')
const amount = ref('')
const note = ref('')

const step = ref<'form' | 'otp' | 'done'>('form')
const transfer = ref<Transfer | null>(null)
const otp = ref('')
const error = ref('')
const fieldErrors = ref<Record<string, string[]>>({})
const busy = ref(false)
const cooldown = ref(0) // giây còn lại của 429/423
const otpLeft = ref(0)

// DD UI §3: giữ key khi gửi lại cùng nội dung; đổi nội dung hoặc có kết quả cuối thì sinh key mới.
// Key được lưu ở pending.ts nên còn nguyên sau khi rời trang hay tải lại.
let key = ''
const resent = ref(false) // lệnh đang xử lý dùng lại key của một lần gửi trước
const restored = ref(false) // form được điền lại từ lệnh chưa rõ kết quả
let restoredKey: string | null = null
let timer: number | undefined

const activeAccounts = computed(() => accounts.value.filter((a) => a.status === 'ACTIVE'))
const amountOk = computed(() => /^[1-9]\d{0,14}$/.test(amount.value))
const destOk = computed(() => /^\d{12}$/.test(destination.value))
const canSubmit = computed(
  () => !busy.value && !sending.value && cooldown.value === 0 && !!sourceId.value && amountOk.value && destOk.value && note.value.length <= 140,
)
const otpOk = computed(() => /^\d{6}$/.test(otp.value))

function tick() {
  if (cooldown.value > 0) cooldown.value -= 1
  if (otpLeft.value > 0) otpLeft.value -= 1
}

async function loadAccounts() {
  accounts.value = await accountApi.list()
  if (!activeAccounts.value.some((a) => a.accountId === sourceId.value)) sourceId.value = activeAccounts.value[0]?.accountId ?? ''
}

onMounted(async () => {
  timer = window.setInterval(tick, 1000)
  try {
    accounts.value = await accountApi.list()
    const from = String(route.query.from ?? '')
    sourceId.value = activeAccounts.value.find((a) => a.accountId === from)?.accountId ?? activeAccounts.value[0]?.accountId ?? ''
    restorePending()
  } catch {
    error.value = 'Không tải được danh sách tài khoản'
  }
})
onBeforeUnmount(() => window.clearInterval(timer))

function restorePending() {
  const pending = internalPending.latestFor(accounts.value.map((a) => a.accountId))
  if (!pending) return
  const { body } = pending
  if (activeAccounts.value.some((a) => a.accountId === body.sourceAccountId)) sourceId.value = body.sourceAccountId
  destination.value = body.destinationAccountNumber
  amount.value = body.amount
  note.value = body.note ?? ''
  restored.value = true
  restoredKey = pending.key
}

/** Lệnh đã có kết quả dứt khoát: bỏ key đang treo. */
function settle() {
  internalPending.forget(key)
  restored.value = false
  restoredKey = null
}

function handleError(e: unknown) {
  error.value = isUnknownOutcome(e) ? UNKNOWN_OUTCOME : describeError(e)
  if (e instanceof ApiRequestError && e.status >= 500 && e.error.correlationId) {
    error.value += ` (mã ${e.error.correlationId})`
  }
  if (e instanceof ApiRequestError) {
    fieldErrors.value = fieldErrorsOf(e)
    if (e.error.retryAfterSeconds) cooldown.value = e.error.retryAfterSeconds
  }
}

async function submit() {
  if (!canSubmit.value) return
  // Key khôi phục đã biến mất: lệnh đó đã có kết quả ở nơi khác, không được tự sinh key mới.
  if (restoredKey && !internalPending.has(restoredKey)) {
    restoredKey = null
    restored.value = false
    reset()
    error.value = ALREADY_HANDLED
    return
  }
  const body: CreateTransferBody = {
    sourceAccountId: sourceId.value,
    destinationAccountNumber: destination.value,
    amount: amount.value,
    ...(note.value.trim() ? { note: note.value.trim() } : {}),
  }
  const pending = internalPending.remember(body)
  key = pending.key
  resent.value = pending.reused
  busy.value = true
  sending.value = 'internal'
  error.value = ''
  fieldErrors.value = {}
  try {
    transfer.value = await transferApi.create(key, body)
    afterTransfer()
  } catch (e) {
    if (isDefinitiveRejection(e)) settle()
    handleError(e)
  } finally {
    busy.value = false
    sending.value = null
  }
}

function afterTransfer() {
  const t = transfer.value
  if (t?.status === 'PENDING_OTP') {
    step.value = 'otp'
    otp.value = ''
    otpLeft.value = t.otpExpiresAt ? Math.max(0, Math.floor((Date.parse(t.otpExpiresAt) - Date.now()) / 1000)) : 0
  } else if (t?.status === 'COMPLETED') {
    settle()
    step.value = 'done'
  } else {
    error.value = 'Trạng thái lệnh chuyển không xác định, vui lòng kiểm tra lịch sử giao dịch'
    step.value = 'form'
  }
}

async function confirm() {
  if (!transfer.value || !otpOk.value || busy.value || sending.value || cooldown.value > 0) return
  busy.value = true
  sending.value = 'internal'
  error.value = ''
  try {
    transfer.value = await transferApi.confirm(transfer.value.transferRef, otp.value)
    otp.value = '' // không giữ OTP sau khi dùng
    if (transfer.value.status === 'COMPLETED') {
      settle()
      step.value = 'done'
    } else {
      error.value = 'Trạng thái lệnh chuyển không xác định, vui lòng kiểm tra lịch sử giao dịch'
      step.value = 'form'
    }
  } catch (e) {
    otp.value = ''
    handleError(e)
    // Lệnh đã FAILED (422: hết hạn OTP hoặc lỗi nghiệp vụ): quay lại form, tạo lệnh mới.
    if (e instanceof ApiRequestError && e.status === 422) {
      settle()
      step.value = 'form'
    }
  } finally {
    busy.value = false
    sending.value = null
  }
}

/** Gửi lại một lệnh chờ OTP thì response không còn OTP demo: cho bỏ lệnh cũ (nó tự hết hạn, chưa trừ tiền). */
function abandonOtp() {
  settle()
  resent.value = false
  transfer.value = null
  otp.value = ''
  error.value = ''
  step.value = 'form'
}

function reset() {
  step.value = 'form'
  transfer.value = null
  destination.value = ''
  amount.value = ''
  note.value = ''
  otp.value = ''
  error.value = ''
  resent.value = false
  // Số dư vừa đổi; không tải được thì giữ số cũ.
  loadAccounts().catch(() => {})
}
</script>

<template>
  <section class="mx-auto max-w-xl">
    <h1 class="page-title mb-4">Chuyển tiền nội bộ</h1>

    <TransferForm
      v-if="step === 'form'"
      v-model:source-id="sourceId"
      v-model:destination="destination"
      v-model:amount="amount"
      v-model:note="note"
      :accounts="activeAccounts"
      :field-errors="fieldErrors"
      :error="error"
      :cooldown="cooldown"
      :busy="busy || !!sending"
      :restored="restored"
      :amount-ok="amountOk"
      :destination-ok="destOk"
      :can-submit="canSubmit"
      @submit="submit"
    />
    <TransferOtp
      v-else-if="step === 'otp' && transfer"
      v-model:otp="otp"
      :transfer="transfer"
      :error="error"
      :cooldown="cooldown"
      :busy="busy"
      :resent="resent"
      :seconds-left="otpLeft"
      :can-confirm="otpOk && !busy && !sending && cooldown === 0"
      @confirm="confirm"
      @abandon="abandonOtp"
    />
    <TransferResult v-else-if="step === 'done' && transfer" :transfer="transfer" :resent="resent" @reset="reset" />
  </section>
</template>
