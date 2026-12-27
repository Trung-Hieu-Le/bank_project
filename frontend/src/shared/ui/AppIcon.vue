<script setup lang="ts">
const paths = {
  bank: 'M3 10l9-6 9 6M5 10v8m5-8v8m4-8v8m5-8v8M3 20h18',
  home: 'M3 11l9-8 9 8M5 10v10h5v-6h4v6h5V10',
  send: 'M4 12L3 4l18 8-18 8 1-8zm0 0h9',
  addCard: 'M20 11V7a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h7M3 10h17M18 14v6m-3-3h6',
  bell: 'M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9M13.7 21a2 2 0 0 1-3.4 0',
  logout: 'M15 4h3a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-3M10 8l-4 4 4 4M6 12h9',
  out: 'M7 17L17 7M8 7h9v9',
  in: 'M17 7L7 17M16 17H7V8',
}

export type IconName = keyof typeof paths

defineProps<{ name: IconName }>()
</script>

<template>
  <svg class="h-5 w-5 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
    <path stroke-linecap="round" stroke-linejoin="round" :d="paths[name]" />
  </svg>
</template>
