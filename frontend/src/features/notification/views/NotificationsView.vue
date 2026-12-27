<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { describeError } from '@/shared/errors'
import { notificationApi, type Notification } from '../api'
import NotificationItem from '../components/NotificationItem.vue'
import { useNotificationStore } from '../store'

const store = useNotificationStore()
const items = ref<Notification[]>([])
const nextPage = ref(0)
const hasNext = ref(false)
const loading = ref(false)
const markingAll = ref(false)
const error = ref('')
// Số chưa đọc mà danh sách đang phản ánh: chỉ tải lại khi có thông báo mới hơn.
let shownUnread = 0

async function load() {
  loading.value = true
  error.value = ''
  try {
    const p = await notificationApi.list(nextPage.value)
    // Có thông báo mới giữa hai lần tải thì trang sau lặp lại dòng cũ: bỏ dòng trùng.
    const seen = new Set(items.value.map((n) => n.id))
    items.value.push(...p.items.filter((n) => !seen.has(n.id)))
    hasNext.value = p.hasNext
    nextPage.value += 1
    shownUnread = p.unreadCount
    store.setUnread(p.unreadCount)
  } catch (e) {
    error.value = describeError(e, 'Không tải được thông báo')
  } finally {
    loading.value = false
  }
}

async function prependNew() {
  try {
    const p = await notificationApi.list(0)
    const seen = new Set(items.value.map((n) => n.id))
    items.value.unshift(...p.items.filter((n) => !seen.has(n.id)))
  } catch {
    // Danh sách cũ vẫn dùng được; lần có thông báo sau sẽ tải lại.
  }
}

watch(
  () => store.unreadCount,
  (count) => {
    const grew = count > shownUnread
    shownUnread = count
    if (grew && !loading.value) void prependNew()
  },
)

async function markRead(n: Notification) {
  if (n.read) return
  error.value = ''
  try {
    await notificationApi.markRead(n.id)
    n.read = true
    await store.refresh()
  } catch (e) {
    error.value = describeError(e, 'Không đánh dấu được thông báo')
  }
}

async function markAllRead() {
  markingAll.value = true
  error.value = ''
  try {
    await notificationApi.markAllRead()
    items.value.forEach((n) => (n.read = true))
    store.setUnread(0)
  } catch (e) {
    error.value = describeError(e, 'Không đánh dấu được thông báo')
  } finally {
    markingAll.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="mx-auto max-w-3xl">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <h1 class="page-title">Biến động số dư</h1>
      <button
        type="button"
        class="btn btn-outline"
        :disabled="markingAll || loading || (store.unreadCount === 0 && items.every((n) => n.read))"
        @click="markAllRead"
      >
        Đọc tất cả
      </button>
    </div>
    <p v-if="error" class="alert-error mt-4" role="alert">{{ error }}</p>
    <p v-if="loading && items.length === 0" class="muted mt-4" role="status">Đang tải…</p>
    <p v-if="!loading && !error && items.length === 0" class="card muted mt-4 text-center">Chưa có thông báo.</p>
    <ul class="mt-4 flex flex-col gap-2">
      <NotificationItem v-for="n in items" :key="n.id" :notification="n" @read="markRead(n)" />
    </ul>
    <button v-if="hasNext" type="button" class="btn btn-outline mt-4" :disabled="loading" @click="load">
      Tải thêm
    </button>
    <button v-else-if="error && items.length === 0" type="button" class="btn btn-outline mt-4" :disabled="loading" @click="load">
      Thử lại
    </button>
    <RouterLink class="link mt-4 block" to="/">Về tổng quan</RouterLink>
  </section>
</template>
