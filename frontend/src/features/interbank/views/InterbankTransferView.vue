<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { accountApi, type Account } from '@/features/account/api'
import TransferOtp from '@/features/transfer/components/TransferOtp.vue'
import { ALREADY_HANDLED, describeError, isDefinitiveRejection, isUnknownOutcome } from '@/features/transfer/messages'
import { interbankPending, sending, type InterbankPendingBody } from '@/features/transfer/pending'
import { fieldErrorsOf } from '@/shared/errors'
import { ApiRequestError } from '@/shared/types/api'
import { interbankApi, type Bank, type InterbankOrder } from '../api'
import InterbankForm from '../components/InterbankForm.vue'
import InterbankOrderCard from '../components/InterbankOrderCard.vue'
import InterbankReview from '../components/InterbankReview.vue'
import { useOrderPolling } from '../useOrderPolling'

const UNKNOWN_OUTCOME = 'Chưa rõ kết quả, kiểm tra lịch sử trước khi gửi lại'

const props = defineProps<{ banks: Bank[] }>()

const route = useRoute()
const accounts = ref<Account[]>([])
const sourceId = ref('')
const bankCode = ref('')
const accountNumber = ref('')
const amount = ref('')
const note = ref('')

const step = ref<'form' | 'review' | 'otp' | 'done'>('form')
const order = ref<InterbankOrder | null>(null)
const otp = ref('')
const error = ref('')
const fieldErrors = ref<Record<string, string[]>>({})
const busy = ref(false)
const cooldown = ref(0) // 429/423 của lệnh chuyển

const accountName = ref('')
const inquiring = ref('') // "ngân hàng|số" đang tra
const inquiryError = ref('')
const inquiryCooldown = ref(0) // 429 của tra tên, giới hạn riêng

let key = ''
const resent = ref(false)
const restored = ref<InterbankPendingBody | null>(null)
let restoredKey: string | null = null
let timer: number | undefined

useOrderPolling(order)

const activeAccounts = computed(() => accounts.value.filter((a) => a.status === 'ACTIVE'))
const amountOk = computed(() => /^[1-9]\d{0,14}$/.test(amount.value))
const numberOk = computed(() => /^\d{6,19}$/.test(accountNumber.value))
const bankName = (code: string) => props.banks.find((b) => b.code === code)?.name ?? code

const body = computed<InterbankPendingBody>(() => ({
  sourceAccountId: sourceId.value,
  bankCode: bankCode.value,
  accountNumber: accountNumber.value,
  amount: amount.value,
  ...(note.value.trim() ? { note: note.value.trim() } : {}),
}))
// Gửi lại đúng lệnh đang treo thì không cần tra tên được: server trả lại theo key trước khi tra.
const isRestoredContent = computed(() => !!restored.value && JSON.stringify(restored.value) === JSON.stringify(body.value))
const canInquire = computed(
  () => !!bankCode.value && numberOk.value && !inquiring.value && inquiryCooldown.value === 0 && !accountName.value,
)
const canContinue = computed(
  () =>
    cooldown.value === 0 &&
    !!sourceId.value &&
    !!bankCode.value &&
    numberOk.value &&
    amountOk.value &&
    note.value.length <= 140 &&
    (!!accountName.value || isRestoredContent.value),
)
const otpOk = computed(() => /^\d{6}$/.test(otp.value))
const otpView = computed(() => ({
  amount: order.value?.amount ?? '',
  destinationAccountMasked: `${order.value?.bankCode} ${order.value?.accountNumber}`,
  otp: order.value?.otp,
}))

watch([bankCode, accountNumber], () => {
  accountName.value = ''
  inquiryError.value = ''
})

async function inquire() {
  if (!bankCode.value || !numberOk.value || accountName.value || inquiryCooldown.value > 0) return
  const bank = bankCode.value
  const number = accountNumber.value
  const asked = `${bank}|${number}`
  if (inquiring.value === asked) return // blur và bấm nút cùng lúc
  inquiring.value = asked
  inquiryError.value = ''
  const current = () => asked === `${bankCode.value}|${accountNumber.value}`
  try {
    const found = await interbankApi.nameInquiry(bank, number)
    if (current()) accountName.value = found.accountName
  } catch (e) {
    if (!current()) return
    inquiryError.value = describeError(e)
    if (e instanceof ApiRequestError) {
      fieldErrors.value = fieldErrorsOf(e)
      if (e.error.retryAfterSeconds) inquiryCooldown.value = e.error.retryAfterSeconds
    }
  } finally {
    if (inquiring.value === asked) inquiring.value = ''
  }
}

function tick() {
  if (cooldown.value > 0) cooldown.value -= 1
  if (inquiryCooldown.value > 0) inquiryCooldown.value -= 1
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
  const pending = interbankPending.latestFor(accounts.value.map((a) => a.accountId))
  if (!pending) return
  const saved = pending.body
  if (activeAccounts.value.some((a) => a.accountId === saved.sourceAccountId)) sourceId.value = saved.sourceAccountId
  bankCode.value = saved.bankCode
  accountNumber.value = saved.accountNumber
  amount.value = saved.amount
  note.value = saved.note ?? ''
  restored.value = saved
  restoredKey = pending.key
}

/** Server đã có kết quả cho key này: bỏ key đang treo. */
function settle() {
  interbankPending.forget(key)
  restored.value = null
  restoredKey = null
}

function review() {
  if (!canContinue.value) return
  error.value = ''
  fieldErrors.value = {}
  step.value = 'review'
}

function handleError(e: unknown) {
  // PARTNER_UNAVAILABLE: server chắc chắn chưa tạo lệnh, khác các 5xx còn lại.
  const notCreated = e instanceof ApiRequestError && e.error.code === 'PARTNER_UNAVAILABLE'
  error.value = isUnknownOutcome(e) && !notCreated ? UNKNOWN_OUTCOME : describeError(e)
  if (e instanceof ApiRequestError) {
    if (e.status >= 500 && e.error.correlationId) error.value += ` (mã ${e.error.correlationId})`
    fieldErrors.value = fieldErrorsOf(e)
    if (e.error.retryAfterSeconds) cooldown.value = e.error.retryAfterSeconds
  }
}

async function submit() {
  if (busy.value || sending.value || cooldown.value > 0) return
  // Key khôi phục đã biến mất: lệnh đó đã có kết quả ở nơi khác, không được tự sinh key mới.
  if (restoredKey && !interbankPending.has(restoredKey)) {
    restoredKey = null
    restored.value = null
    reset()
    error.value = ALREADY_HANDLED
    return
  }
  const sent = body.value
  const pending = interbankPending.remember(sent)
  key = pending.key
  resent.value = pending.reused
  busy.value = true
  sending.value = 'interbank'
  error.value = ''
  fieldErrors.value = {}
  try {
    show(await interbankApi.create(key, sent))
  } catch (e) {
    handleError(e)
    if (isDefinitiveRejection(e)) {
      settle()
      step.value = 'form'
    }
  } finally {
    busy.value = false
    sending.value = null
  }
}

/** Hiển thị theo trạng thái lệnh server trả về (tạo, xác nhận hoặc đọc lại). */
function show(result: InterbankOrder) {
  order.value = result
  otp.value = ''
  error.value = ''
  if (result.status === 'PENDING_OTP') {
    step.value = 'otp'
  } else {
    settle()
    step.value = 'done'
  }
}

async function confirm() {
  const current = order.value
  if (!current || !otpOk.value || busy.value || sending.value || cooldown.value > 0) return
  busy.value = true
  sending.value = 'interbank'
  error.value = ''
  const code = otp.value
  otp.value = '' // không giữ OTP sau khi dùng
  try {
    show(await interbankApi.confirm(current.transferRef, code))
  } catch (e) {
    handleError(e)
    if (e instanceof ApiRequestError && (e.status === 422 || e.status === 404)) {
      // Lệnh đã FAILED hoặc không còn: quay lại form, lần sau dùng key mới.
      settle()
      step.value = 'form'
    } else if (isUnknownOutcome(e)) {
      // Xác nhận có thể đã chạy: đọc lại, nếu lệnh đã qua bước OTP thì hiện kết quả.
      try {
        const latest = await interbankApi.get(current.transferRef)
        if (latest.status !== 'PENDING_OTP') show(latest)
      } catch {
        // giữ thông báo "chưa rõ kết quả"
      }
    }
  } finally {
    busy.value = false
    sending.value = null
  }
}

/** Gửi lại lệnh chờ OTP thì không còn OTP demo: cho bỏ lệnh cũ (tự hết hạn, chưa trừ tiền). */
function abandonOtp() {
  settle()
  resent.value = false
  order.value = null
  otp.value = ''
  error.value = ''
  step.value = 'form'
}

function reset() {
  step.value = 'form'
  order.value = null
  bankCode.value = ''
  accountNumber.value = ''
  amount.value = ''
  note.value = ''
  error.value = ''
  resent.value = false
  // Số dư vừa đổi; không tải được thì giữ số cũ.
  loadAccounts().catch(() => {})
}
</script>

<template>
  <section class="mx-auto max-w-xl">
    <h1 class="page-title mb-4">Chuyển tiền liên ngân hàng</h1>

    <InterbankForm
      v-if="step === 'form'"
      v-model:source-id="sourceId"
      v-model:bank-code="bankCode"
      v-model:account-number="accountNumber"
      v-model:amount="amount"
      v-model:note="note"
      :accounts="activeAccounts"
      :banks="banks"
      :account-name="accountName"
      :inquiring="!!inquiring"
      :inquiry-error="inquiryError"
      :inquiry-cooldown="inquiryCooldown"
      :can-inquire="canInquire"
      :field-errors="fieldErrors"
      :error="error"
      :cooldown="cooldown"
      :restored="!!restored"
      :amount-ok="amountOk"
      :number-ok="numberOk"
      :can-continue="canContinue"
      @inquire="inquire"
      @continue="review"
    />
    <InterbankReview
      v-else-if="step === 'review'"
      :body="body"
      :bank-name="bankName(bankCode)"
      :account-name="accountName"
      :source-masked="accounts.find((a) => a.accountId === sourceId)?.accountNumberMasked ?? ''"
      :error="error"
      :cooldown="cooldown"
      :busy="busy || !!sending"
      @confirm="submit"
      @back="step = 'form'"
    />
    <TransferOtp
      v-else-if="step === 'otp' && order"
      v-model:otp="otp"
      :transfer="otpView"
      :error="error"
      :cooldown="cooldown"
      :busy="busy"
      :resent="resent"
      :can-confirm="otpOk && !busy && !sending && cooldown === 0"
      @confirm="confirm"
      @abandon="abandonOtp"
    />
    <InterbankOrderCard v-else-if="step === 'done' && order" :order="order" :bank-name="bankName(order.bankCode)">
      <p v-if="resent" class="alert-warning mt-3">
        Lệnh này được gửi lại từ lần trước (tạo lúc {{ new Date(order.createdAt).toLocaleString('vi-VN') }}): không phát sinh giao dịch thứ hai.
      </p>
      <div class="mt-5 flex flex-wrap items-center gap-4">
        <button type="button" class="btn btn-primary" @click="reset">Chuyển tiếp</button>
        <RouterLink class="link" :to="`/interbank/${order.transferRef}`">Xem chi tiết lệnh</RouterLink>
        <RouterLink class="link" to="/">Về tổng quan</RouterLink>
      </div>
    </InterbankOrderCard>
  </section>
</template>
