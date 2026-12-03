<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import AuthField from '../components/AuthField.vue'
import { useAddress } from '../composables/useAddress'
import { useAuth } from '../composables/useAuth'
import { useToast } from '../composables/useToast'

const router = useRouter()
const { email, signOut, changePassword } = useAuth()
const { draft, exists, loading, saving, error: addressError, notice, load, save } = useAddress()
const { show } = useToast()

const oldPassword = ref('')
const newPassword = ref('')
const passwordError = ref('')
const passwordNotice = ref('')
const changing = ref(false)
const leaving = ref(false)

onMounted(load)

async function onSaveAddress(): Promise<void> {
  await save()
}

async function onChangePassword(): Promise<void> {
  if (changing.value) return
  passwordError.value = ''
  passwordNotice.value = ''
  // 长度先在这里挡一次：服务端也会挡，但没必要为了一格少一位走一趟网络
  if (newPassword.value.length < 8) {
    passwordError.value = '新密码至少 8 位'
    return
  }
  if (newPassword.value === oldPassword.value) {
    passwordError.value = '新密码不能和旧密码一样'
    return
  }
  changing.value = true
  try {
    await changePassword(oldPassword.value, newPassword.value)
    oldPassword.value = ''
    newPassword.value = ''
    passwordNotice.value = '密码已改。旧令牌立刻失效，这台设备已经换上新令牌——不用重新登录'
  } catch (e) {
    passwordError.value = (e as Error).message
  } finally {
    changing.value = false
  }
}

async function onSignOut(): Promise<void> {
  if (leaving.value) return
  leaving.value = true
  try {
    await signOut()
  } finally {
    // 服务端删不掉也要走：本地那枚已经在 signOut 里抹掉了，留在个人页毫无意义
    leaving.value = false
    show('已退出登录')
    await router.replace({ name: 'login' })
  }
}
</script>

<template>
  <div class="me">
    <header class="me-head">
      <RouterLink to="/" class="me-back" title="回到对话">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"
             stroke-linecap="round" stroke-linejoin="round">
          <path d="M15 18l-6-6 6-6" />
        </svg>
        <span>对话</span>
      </RouterLink>
      <h1>个人</h1>
    </header>

    <main class="me-body">
      <!-- 1. 账号：只有邮箱和自己的入口，没有可改的东西，所以只放一个退出 -->
      <section class="me-card">
        <h2>账号</h2>
        <p class="me-email">{{ email || '（这台设备记不住邮箱，重新登录一次即可）' }}</p>
        <p class="me-hint">健康记忆只归这个账号，换账号看到的是另一份。</p>
        <button class="me-logout" type="button" :disabled="leaving" @click="onSignOut">
          {{ leaving ? '正在退出…' : '退出登录' }}
        </button>
      </section>

      <!-- 2. 收货地址：一账号一条，第二次保存是覆盖 -->
      <section class="me-card">
        <h2>收货地址</h2>
        <p class="me-hint">
          {{ exists ? '下单时直接用这一条，改了会覆盖。' : '填一次，下单时就不用再填。' }}
        </p>

        <p v-if="loading" class="me-hint">读取中…</p>

        <form v-else @submit.prevent="onSaveAddress">
          <AuthField v-model="draft.recipient" label="收货人" autocomplete="name"
                     placeholder="真实姓名" :disabled="saving" />
          <AuthField v-model="draft.phone" label="手机号" type="tel" autocomplete="tel"
                     placeholder="11 位手机号" :disabled="saving" />
          <AuthField v-model="draft.region" label="省市区" autocomplete="address-level1"
                     placeholder="四川省 成都市 武侯区" :disabled="saving" />
          <AuthField v-model="draft.detail" label="详细地址" autocomplete="street-address"
                     placeholder="街道、门牌号、楼栋" :disabled="saving" />

          <p v-if="addressError" class="form-error" role="alert">{{ addressError }}</p>
          <p v-if="notice" class="me-ok" role="status">{{ notice }}</p>

          <button class="primary" type="submit" :disabled="saving">
            {{ saving ? '保存中…' : (exists ? '更新地址' : '保存地址') }}
          </button>
        </form>
      </section>

      <!-- 3. 改密码：只要旧密码与新密码，不要求邮箱验证码 -->
      <section class="me-card">
        <h2>修改密码</h2>
        <p class="me-hint">
          不用收验证码。改完这台设备不用重新登录，<strong>其他设备上的登录会立刻失效</strong>。
        </p>

        <form @submit.prevent="onChangePassword">
          <AuthField v-model="oldPassword" label="旧密码" type="password"
                     autocomplete="current-password" placeholder="现在用的密码" :disabled="changing" />
          <AuthField v-model="newPassword" label="新密码" type="password"
                     autocomplete="new-password" placeholder="至少 8 位" :disabled="changing" />

          <p v-if="passwordError" class="form-error" role="alert">{{ passwordError }}</p>
          <p v-if="passwordNotice" class="me-ok" role="status">{{ passwordNotice }}</p>

          <button class="primary" type="submit" :disabled="changing">
            {{ changing ? '修改中…' : '修改密码' }}
          </button>
        </form>
      </section>
    </main>

    <p class="disclaimer">非医疗器械，不提供诊疗服务。如有不适请及时就医。</p>
  </div>
</template>
