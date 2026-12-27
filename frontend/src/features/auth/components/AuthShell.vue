<script setup lang="ts">
import AppIcon from '@/shared/ui/AppIcon.vue'
</script>

<template>
  <div class="mx-auto flex min-h-screen max-w-[1120px] flex-col justify-center gap-6 px-4 py-8 sm:px-6 lg:grid lg:grid-cols-2 lg:content-center lg:items-center lg:gap-12">
    <aside class="bg-primary rounded-2xl p-6 text-white lg:p-10">
      <p class="font-display flex items-center gap-2 text-lg font-bold">
        <span class="flex h-9 w-9 items-center justify-center rounded-xl bg-white/10"><AppIcon name="bank" /></span>
        VND Bank
      </p>
      <p class="font-display mt-4 text-2xl font-bold tracking-tight lg:mt-8 lg:text-4xl">Ngân hàng số minh bạch từng giao dịch</p>
      <p class="text-on-primary-container mt-3 hidden text-sm sm:block">
        Mở tài khoản thanh toán VND, chuyển tiền nội bộ có xác thực OTP và theo dõi biến động số dư.
      </p>
      <p class="badge bg-gold text-on-gold mt-4">Bản mô phỏng, chỉ dùng dữ liệu giả</p>
    </aside>
    <div class="card w-full max-w-md self-center lg:justify-self-center"><slot /></div>
  </div>
</template>
