<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { describeError } from '@/shared/errors'
import { interbankApi, type Bank, type InterbankOrder } from '../api'
import InterbankOrderCard from '../components/InterbankOrderCard.vue'
import { useOrderPolling } from '../useOrderPolling'

const route = useRoute()
const order = ref<InterbankOrder | null>(null)
const banks = ref<Bank[]>([])
const loading = ref(false)
const error = ref('')
const bankName = computed(() => banks.value.find((b) => b.code === order.value?.bankCode)?.name)
useOrderPolling(order)

async function load() {
  const id = String(route.params.ref ?? '')
  loading.value = true
  error.value = ''
  try {
    const found = await interbankApi.get(id)
    if (id === String(route.params.ref)) order.value = found
  } catch (e) {
    if (id === String(route.params.ref)) error.value = describeError(e, 'Không tải được lệnh chuyển')
  } finally {
    if (id === String(route.params.ref)) loading.value = false
  }
}

watch(
  () => route.params.ref,
  (id) => {
    if (!id) return // đang rời trang
    order.value = null
    void load()
  },
  { immediate: true },
)
// Tên ngân hàng chỉ để hiển thị: lỗi thì dùng mã.
interbankApi.banks().then((b) => (banks.value = b), () => {})
</script>

<template>
  <section class="mx-auto max-w-xl">
    <h1 class="page-title mb-4">Lệnh chuyển liên ngân hàng</h1>
    <p v-if="loading && !order" class="muted" role="status">Đang tải…</p>
    <p v-if="error" class="alert-error" role="alert">{{ error }}</p>
    <button v-if="error" type="button" class="btn btn-outline mt-3" :disabled="loading" @click="load">Thử lại</button>
    <InterbankOrderCard v-if="order" :order="order" :bank-name="bankName" />
    <RouterLink class="link mt-4 block" to="/">Về tổng quan</RouterLink>
  </section>
</template>
