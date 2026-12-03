import { computed, ref } from 'vue'
import {
  login as loginRequest,
  logout as logoutRequest,
  register as registerRequest,
  resetPassword as resetPasswordRequest,
  sendCode,
  type CodePurpose,
} from '../api/auth'
import { setToken, token } from '../api/http'

const EMAIL_KEY = 'ha.email'

function readEmail(): string {
  try {
    return localStorage.getItem(EMAIL_KEY) ?? ''
  } catch {
    return ''
  }
}

// 模块级单例：头部、聊天页、个人页读的是同一份登录态
const email = ref(readEmail())

function remember(value: string): void {
  email.value = value
  try {
    if (value) localStorage.setItem(EMAIL_KEY, value)
    else localStorage.removeItem(EMAIL_KEY)
  } catch {
    // 存不下就只留内存，刷新后显示"已登录但不知道是谁"
  }
}

/**
 * 登录态。令牌由请求层持有，这里只管"谁"和那几个动作。
 */
export function useAuth() {
  const authed = computed(() => token.value !== '')

  async function signIn(address: string, password: string): Promise<void> {
    const issued = await loginRequest(address, password)
    setToken(issued.token)
    remember(address)
  }

  async function signUp(address: string, code: string, password: string): Promise<void> {
    const issued = await registerRequest(address, code, password)
    setToken(issued.token)
    remember(address)
  }

  async function signOut(): Promise<void> {
    try {
      await logoutRequest()
    } finally {
      // 服务端删不掉也要把本地那枚抹掉，否则界面会一直以为自己是登录的
      setToken('')
      remember('')
    }
  }

  function requestCode(address: string, purpose: CodePurpose): Promise<void> {
    return sendCode(address, purpose)
  }

  async function resetPassword(address: string, code: string, password: string): Promise<void> {
    // 重设之后服务端会作废全部旧令牌，本地这枚也不能再留着
    await resetPasswordRequest(address, code, password)
    setToken('')
    remember('')
  }

  return { authed, email, signIn, signUp, signOut, requestCode, resetPassword }
}
