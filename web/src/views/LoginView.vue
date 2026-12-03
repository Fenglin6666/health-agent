<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AuthField from '../components/AuthField.vue'
import AuthShell from '../components/AuthShell.vue'
import { useAuth } from '../composables/useAuth'

const route = useRoute()
const router = useRouter()
const { signIn } = useAuth()

const email = ref('')
const password = ref('')
const error = ref('')
const busy = ref(false)

// 被挤掉时带 reason 回来，说明一句；否则用户会以为自己点错了
const kicked = computed(() => route.query.reason === 'expired')

async function submit(): Promise<void> {
  if (busy.value) return
  error.value = ''
  busy.value = true
  try {
    await signIn(email.value.trim(), password.value)
    const back = typeof route.query.redirect === 'string' ? route.query.redirect : '/'
    await router.replace(back)
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <AuthShell
    title="登录"
    :hint="kicked ? '你已退出，请重新登录' : '登录后，这次的对话会被记住'"
    :error="error"
    :busy="busy"
    submit-text="登录"
    busy-text="登录中…"
    @submit="submit"
  >
    <AuthField v-model="email" label="邮箱" type="email" autocomplete="username"
               placeholder="you@example.com" :disabled="busy" />
    <AuthField v-model="password" label="密码" type="password" autocomplete="current-password"
               placeholder="至少 8 位" :disabled="busy" />

    <template #alt>
      还没有账号？<RouterLink to="/register">注册</RouterLink>
      <span class="dot">·</span>
      <RouterLink to="/reset">忘记密码</RouterLink>
      <span class="dot">·</span>
      <RouterLink to="/">先不登录，直接问</RouterLink>
    </template>
  </AuthShell>
</template>
