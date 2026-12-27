<script setup lang="ts">
import { ref } from 'vue'
import { describeError } from '@/shared/errors'
import { ACCOUNT_MAX_PER_USER_HINT } from '@/shared/limits'
import AppIcon from '@/shared/ui/AppIcon.vue'
import { accountApi, type Account } from '../api'

const opened = ref<Account | null>(null)
const error = ref('')
const submitting = ref(false)
// Giữ key khi gửi lại sau lỗi mạng (không tạo trùng); sinh key mới sau khi mở thành công.
let key: string | null = null

async function open() {
  if (submitting.value) return
  submitting.value = true
  error.value = ''
  try {
    if (key === null) key = crypto.randomUUID()
    opened.value = await accountApi.open(key)
    key = null
  } catch (e) {
    error.value = describeError(e, 'Không mở được tài khoản')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section>
    <h1 class="page-title">Mở tài khoản</h1>
    <p class="muted mt-1">Tài khoản thanh toán VND, số tài khoản 12 chữ số được cấp ngay.</p>
    <div class="mt-5 grid items-start gap-4 lg:grid-cols-[2fr_1fr]">
      <div class="flex flex-col gap-4">
        <div class="card">
          <p class="text-sm">Loại tiền: <b>VND</b> · Số dư ban đầu: <b>0 ₫</b></p>
          <p v-if="error" class="alert-error mt-3" role="alert">{{ error }}</p>
          <button type="button" class="btn btn-primary mt-4 w-full sm:w-auto" :disabled="submitting" @click="open">
            <AppIcon name="addCard" />{{ submitting ? 'Đang mở...' : 'Mở tài khoản' }}
          </button>
        </div>
        <div v-if="opened" class="card border-success" role="status">
          <p class="text-success font-semibold">Mở tài khoản thành công</p>
          <p class="mt-2 text-sm">Đã mở tài khoản <span class="font-mono">{{ opened.accountNumberMasked }}</span>.</p>
          <div class="mt-4 flex flex-wrap gap-3">
            <RouterLink class="btn btn-outline" to="/">Về Tổng quan</RouterLink>
            <RouterLink class="btn btn-outline" :to="{ path: '/transfer', query: { from: opened.accountId } }">Chuyển tiền</RouterLink>
          </div>
        </div>
      </div>
      <div class="card bg-surface-low">
        <h2 class="font-display font-semibold">Quy định mở tài khoản</h2>
        <ol class="muted mt-3 list-decimal space-y-2 pl-5">
          <li>Mỗi lần bấm nút tạo một tài khoản thanh toán VND mới đứng tên bạn.</li>
          <li>Mỗi người được mở tối đa {{ ACCOUNT_MAX_PER_USER_HINT }} tài khoản.</li>
          <li>Tài khoản mới có số dư 0 đồng.</li>
          <li>Để có tiền, hãy nhận chuyển khoản từ người khác bằng số tài khoản của bạn.</li>
        </ol>
      </div>
    </div>
  </section>
</template>
