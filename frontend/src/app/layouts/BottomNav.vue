<script setup lang="ts">
import AppIcon from '@/shared/ui/AppIcon.vue'
import { navLinks } from './navLinks'
</script>

<template>
  <nav
    class="border-outline-variant fixed inset-x-0 bottom-0 z-10 grid grid-cols-3 border-t bg-white pb-[env(safe-area-inset-bottom)] md:hidden"
    aria-label="Điều hướng dưới"
  >
    <RouterLink
      v-for="l in navLinks"
      :key="l.to"
      :to="l.to"
      class="text-on-surface-variant flex flex-col items-center gap-0.5 py-2 text-xs font-semibold"
      exact-active-class="!text-primary bg-secondary-container"
    >
      <AppIcon :name="l.icon" />
      {{ l.label }}
    </RouterLink>
  </nav>
</template>
