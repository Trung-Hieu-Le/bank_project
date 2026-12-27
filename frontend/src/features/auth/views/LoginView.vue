<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { describeError, fieldErrorsOf } from '@/shared/errors'
import TextField from '@/shared/ui/TextField.vue'
import AuthShell from '../components/AuthShell.vue'
import { useAuthStore } from '../store'

const auth = useAuthStore()
const router = useRouter()
const phone = ref('')
const password = ref('')
const error = ref('')
const fieldErrors = ref<Record<string, string[]>>({})

async function submit() {
  error.value = ''
  fieldErrors.value = {}
  try {
    await auth.login(phone.value, password.value)
    await router.push('/')
  } catch (e) {
    fieldErrors.value = fieldErrorsOf(e)
    error.value = describeError(e, 'Không đăng nhập được')
  }
}
</script>

<template>
  <AuthShell>
    <form class="flex flex-col gap-4" @submit.prevent="submit">
      <h1 class="page-title">Đăng nhập</h1>
      <TextField v-model="phone" label="Số điện thoại" :errors="fieldErrors.phone" type="tel" placeholder="09xx xxx xxx" autocomplete="username" />
      <TextField v-model="password" label="Mật khẩu" :errors="fieldErrors.password" type="password" placeholder="Nhập mật khẩu" autocomplete="current-password" />
      <p v-if="error" class="alert-error" role="alert">{{ error }}</p>
      <button class="btn btn-primary">Đăng nhập</button>
      <p class="muted text-center">Chưa có tài khoản? <RouterLink to="/register" class="link">Đăng ký</RouterLink></p>
    </form>
  </AuthShell>
</template>
