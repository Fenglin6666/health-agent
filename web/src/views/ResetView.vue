<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import AuthField from '../components/AuthField.vue'
import AuthShell from '../components/AuthShell.vue'
import { useAuth } from '../composables/useAuth'
import { useEmailCode } from '../composables/useEmailCode'
import { useToast } from '../composables/useToast'

const router = useRouter()
const { resetPassword } = useAuth()
const { show } = useToast()
// 文案不跟着"这个邮箱有没有注册"变——变一下就成了枚举工具
const { email, code, error, sending, left, running, send } = useEmailCode(
  'reset', '如果这个邮箱有账号，验证码已经发出',
)

const password = ref('')
const busy = ref(false)

async function submit(): Promise<void> {
  if (busy.value) return
  error.value = ''
  if (password.value.length < 8) {
    error.value = '密码至少 8 位'
    return
  }
  busy.value = true
  try {
    await resetPassword(email.value.trim(), code.value.trim(), password.value)
    show('密码已重设，用新密码登录')
    await router.replace('/login')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <AuthShell
    title="重设密码"
    hint="验证码发到注册邮箱。重设后，其他设备上的登录会全部失效。"
    :error="error"
    :busy="busy"
    submit-text="重设密码"
    busy-text="提交中…"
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
    <AuthField v-model="password" label="新密码" type="password" autocomplete="new-password"
               placeholder="至少 8 位" :disabled="busy" />

    <template #alt>
      想起来了？<RouterLink to="/login">返回登录</RouterLink>
    </template>
  </AuthShell>
</template>
