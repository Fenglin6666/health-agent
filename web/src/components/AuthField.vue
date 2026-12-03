<script setup lang="ts">
defineProps<{
  label: string
  type?: string
  placeholder?: string
  autocomplete?: string
  disabled?: boolean
}>()

const model = defineModel<string>({ required: true })
</script>

<template>
  <label class="field">
    <span class="field-label">{{ label }}</span>
    <div class="field-row">
      <input
        v-model="model"
        :type="type ?? 'text'"
        :placeholder="placeholder"
        :autocomplete="autocomplete"
        :disabled="disabled"
      />
      <!-- 验证码那一行要在这里塞"发送"按钮 -->
      <slot name="action" />
    </div>
  </label>
</template>
