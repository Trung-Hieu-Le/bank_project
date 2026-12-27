<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { accountApi, type HistoryItem } from '../api'
import HistoryRow from '../components/HistoryRow.vue'

const route = useRoute()
const items = ref<HistoryItem[]>([])
const page = ref(0)
const hasNext = ref(false)
const loading = ref(false)
const error = ref('')

async function load() {
  const accountId = String(route.params.accountId)
  loading.value = true
  error.value = ''
  try {
    const p = await accountApi.history(accountId, page.value)
    if (accountId !== String(route.params.accountId)) return // đã đổi tài khoản: bỏ kết quả cũ
    items.value.push(...p.items)
    hasNext.value = p.hasNext
    page.value += 1
  } catch {
    if (accountId === String(route.params.accountId)) error.value = 'Không tải được lịch sử giao dịch'
  } finally {
    if (accountId === String(route.params.accountId)) loading.value = false
  }
}
watch(
  () => route.params.accountId,
  () => {
    items.value = []
    page.value = 0
    hasNext.value = false
    load()
  },
  { immediate: true },
)
</script>

<template>
  <section class="mx-auto max-w-3xl">
    <h1 class="page-title">Lịch sử giao dịch</h1>
    <p v-if="error" class="alert-error mt-4" role="alert">{{ error }}</p>
    <p v-if="loading && items.length === 0" class="muted mt-4" role="status">Đang tải…</p>
    <p v-if="!loading && !error && items.length === 0" class="card muted mt-4 text-center">Chưa có giao dịch.</p>
    <ul v-if="items.length > 0" class="card divide-outline-variant mt-4 divide-y py-1">
      <HistoryRow v-for="i in items" :key="i.transferRef + i.direction" :item="i" />
    </ul>
    <button v-if="hasNext" type="button" class="btn btn-outline mt-4" :disabled="loading" @click="load">Tải thêm</button>
    <RouterLink class="link mt-4 block" to="/">Về tổng quan</RouterLink>
  </section>
</template>
