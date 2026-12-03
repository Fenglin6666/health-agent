<script setup lang="ts">
defineProps<{
  title: string
  hint?: string
  error?: string
  busy?: boolean
  submitText?: string
  busyText?: string
}>()

const emit = defineEmits<{ (e: 'submit'): void }>()
</script>

<template>
  <div class="auth">
    <div class="auth-card">
      <div class="brand auth-brand">
        <span class="mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"
               stroke-linecap="round" stroke-linejoin="round">
            <path d="M3 12h4l2-5 3 10 2.5-5H21" />
          </svg>
        </span>
        <div class="brand-text">
          <h1>健康管家</h1>
        </div>
      </div>

      <h2 class="auth-title">{{ title }}</h2>
      <p v-if="hint" class="auth-hint">{{ hint }}</p>

      <form @submit.prevent="emit('submit')">
        <slot />

        <!-- 三张页面共用这一处错误样式，不各写一份 -->
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>

        <button class="primary" type="submit" :disabled="busy">
          {{ busy ? (busyText ?? '处理中…') : (submitText ?? '继续') }}
        </button>
      </form>

      <p class="auth-alt"><slot name="alt" /></p>
    </div>

    <p class="disclaimer">非医疗器械，不提供诊疗服务。如有不适请及时就医。</p>
  </div>
</template>
