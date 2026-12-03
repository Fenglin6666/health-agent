<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import AuthField from '../components/AuthField.vue'
import AuthShell from '../components/AuthShell.vue'
import { useAuth } from '../composables/useAuth'
import { useEmailCode } from '../composables/useEmailCode'

const router = useRouter()
const { signUp } = useAuth()
const { email, code, error, sending, left, running, send } = useEmailCode(
  'register', '验证码已发出，检查一下邮箱',
)

const password = ref('')
const busy = ref(false)

async function submit(): Promise<void> {
  if (busy.value) return
  error.value = ''
  if (password.value.length < 8) {
    // 服务端也要 8 位，先在这里挡住，省一枚验证码
    error.value = '密码至少 8 位'
    return
  }
  busy.value = true
  try {
    await signUp(email.value.trim(), code.value.trim(), password.value)
    await router.replace('/')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <AuthShell
    title="注册"
    hint="注册即登录。之前匿名时的对话不会被认领，从这一刻开始记。"
    :error="error"
    :busy="busy"
    submit-text="注册并登录"
    busy-text="注册中…"
    @submit="submit"
  >
    <AuthField v-model="email" label="邮箱" type="email" autocomplete="username"
               placeholder="you@example.com" :disabled="busy" />
    <AuthField v-model="code" label="验证码" autocomplete="one-time-code"
               placeholder="6 位数字" :disabled="busy">
      <template #action>
        <button class="ghost" type="button" :disabled="running || sending" @click="send">
          {{ running ? `${left} 秒后重发` : (sending ? '发送中…' : '发送验证码') }}
        </button>
      </template>
    </AuthField>
    <AuthField v-model="password" label="密码" type="password" autocomplete="new-password"
               placeholder="至少 8 位" :disabled="busy" />

    <template #alt>
      已经有账号？<RouterLink to="/login">登录</RouterLink>
      <span class="dot">·</span>
      <RouterLink to="/">先不登录，直接问</RouterLink>
    </template>
  </AuthShell>
</template>
