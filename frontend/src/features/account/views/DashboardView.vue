<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { describeError } from '@/shared/errors'
import { formatVnd } from '@/shared/money'
import { accountApi, type Account, type Profile } from '../api'
import AccountCard from '../components/AccountCard.vue'
import BalanceSummary from '../components/BalanceSummary.vue'

const me = ref<Profile | null>(null)
const accounts = ref<Account[]>([])
const error = ref('')
const loading = ref(true)
const loaded = computed(() => !loading.value && !error.value)

// Tổng và số lượng chỉ tính tài khoản ACTIVE; danh sách bên dưới vẫn hiện mọi tài khoản.
const activeAccounts = computed(() => accounts.value.filter((a) => a.status === 'ACTIVE'))
// Cộng bằng BigInt, không dùng số thực cho tiền. Có số dư sai định dạng thì không hiển thị tổng.
const total = computed(() =>
  loaded.value && activeAccounts.value.every((a) => /^\d+$/.test(a.balance))
    ? formatVnd(activeAccounts.value.reduce((sum, a) => sum + BigInt(a.balance), 0n))
    : null,
)

// Số đầy đủ chỉ nằm trong bộ nhớ của trang này; ẩn đi hay rời trang là mất.
const revealed = ref<Record<string, string>>({})
const revealErrors = ref<Record<string, string>>({})
const loadingId = ref('')

async function toggleNumber(accountId: string) {
  delete revealErrors.value[accountId]
  if (revealed.value[accountId]) {
    delete revealed.value[accountId]
    return
  }
  loadingId.value = accountId
  try {
    revealed.value[accountId] = (await accountApi.number(accountId)).accountNumber
  } catch (e) {
    revealErrors.value[accountId] = describeError(e, 'Không lấy được số tài khoản')
  } finally {
    loadingId.value = ''
  }
}

onMounted(async () => {
  try {
    ;[me.value, accounts.value] = await Promise.all([accountApi.me(), accountApi.list()])
  } catch {
    error.value = 'Không tải được thông tin tài khoản'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <section class="flex flex-col gap-6">
    <BalanceSummary :display-name="me?.displayName ?? null" :total="total" :account-count="loaded ? activeAccounts.length : null" />

    <p v-if="error" class="alert-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="muted" role="status">Đang tải…</p>
    <div v-else-if="!error && accounts.length === 0" class="card text-center">
      <p class="muted">Chưa có tài khoản.</p>
      <RouterLink class="btn btn-primary mt-3" to="/accounts/open">Xem hướng dẫn và mở tài khoản</RouterLink>
    </div>

    <div v-if="accounts.length > 0">
      <h2 class="font-display text-xl font-semibold">Tài khoản thanh toán của bạn</h2>
      <ul class="mt-3 grid gap-4 md:grid-cols-2">
        <AccountCard
          v-for="a in accounts"
          :key="a.accountId"
          :account="a"
          :full-number="revealed[a.accountId]"
          :error="revealErrors[a.accountId]"
          :toggle-disabled="loadingId !== ''"
          @toggle-number="toggleNumber(a.accountId)"
        />
      </ul>
    </div>
  </section>
</template>
