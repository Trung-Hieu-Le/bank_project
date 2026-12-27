<script setup lang="ts">
import { computed, useId } from 'vue'

// Thuộc tính còn lại (type, placeholder, autocomplete...) được gắn vào ô nhập, không phải thẻ bao.
defineOptions({ inheritAttrs: false })

const props = defineProps<{ label: string; errors?: string[] }>()
const model = defineModel<string>({ required: true })

const id = useId()
const errorId = `${id}-error`
const invalid = computed(() => !!props.errors?.length)
</script>

<template>
  <div class="field">
    <label :for="id">{{ label }}</label>
    <input
      :id="id"
      v-model="model"
      v-bind="$attrs"
      class="input"
      :aria-invalid="invalid || undefined"
      :aria-describedby="invalid ? errorId : undefined"
    />
    <slot />
    <!-- Lỗi nằm ngoài label để không trở thành tên của ô nhập. -->
    <div v-if="invalid" :id="errorId" role="alert">
      <span v-for="m in errors" :key="m" class="field-error block">{{ m }}</span>
    </div>
  </div>
</template>
