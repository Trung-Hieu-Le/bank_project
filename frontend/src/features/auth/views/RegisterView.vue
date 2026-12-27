<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { describeError, fieldErrorsOf } from '@/shared/errors'
import TextField from '@/shared/ui/TextField.vue'
import { authApi } from '../api'
import AuthShell from '../components/AuthShell.vue'

const router = useRouter()
const phone = ref('')
const password = ref('')
const displayName = ref('')
const error = ref('')
const fieldErrors = ref<Record<string, string[]>>({})

async function submit() {
  error.value = ''
  fieldErrors.value = {}
  try {
    await authApi.register(phone.value, password.value, displayName.value)
    await router.push('/login')
  } catch (e) {
    fieldErrors.value = fieldErrorsOf(e)
    error.value = describeError(e, 'Không đăng ký được')
  }
}
</script>

<template>
  <AuthShell>
    <form class="flex flex-col gap-4" @submit.prevent="submit">
      <h1 class="page-title">Đăng ký</h1>
      <TextField v-model="displayName" label="Tên hiển thị" :errors="fieldErrors.displayName" placeholder="Ví dụ: Nguyễn Văn A" />
      <TextField v-model="phone" label="Số điện thoại" :errors="fieldErrors.phone" type="tel" placeholder="09xx xxx xxx" autocomplete="username" />
      <TextField v-model="password" label="Mật khẩu" :errors="fieldErrors.password" type="password" placeholder="Ít nhất 8 ký tự, có chữ và số" autocomplete="new-password" />
      <p v-if="error" class="alert-error" role="alert">{{ error }}</p>
      <button class="btn btn-primary">Đăng ký</button>
      <RouterLink to="/login" class="link text-center">Đã có tài khoản</RouterLink>
    </form>
  </AuthShell>
</template>
