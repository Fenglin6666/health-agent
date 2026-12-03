import { ref } from 'vue'
import { ApiError } from '../api/http'
import type { CodePurpose } from '../api/auth'
import { useAuth } from './useAuth'
import { useCountdown } from './useCountdown'
import { useToast } from './useToast'

/**
 * 邮箱 + 验证码这一对字段的行为：发送、60 秒倒计时、错误文案。
 *
 * <p>注册与重设密码两页共用，包括"服务端说太频繁时本地也跟着倒计时"这条——
 * 不跟着倒计时，按钮就一直可点，点一次一个 429。
 *
 * @param purpose  verify 码用途
 * @param sentText 发出后的提示，重设页不能暗示"这个邮箱有账号"
 */
export function useEmailCode(purpose: CodePurpose, sentText: string) {
  const { requestCode } = useAuth()
  const { show } = useToast()
  const { left, running, start } = useCountdown()

  const email = ref('')
  const code = ref('')
  const error = ref('')
  const sending = ref(false)

  async function send(): Promise<void> {
    if (running.value || sending.value) return
    error.value = ''
    if (!email.value.trim()) {
      error.value = '先填邮箱，验证码要发到那里'
      return
    }
    sending.value = true
    try {
      await requestCode(email.value.trim(), purpose)
      show(sentText)
      start()
    } catch (e) {
      error.value = (e as Error).message
      if (e instanceof ApiError && e.status === 429) start()
    } finally {
      sending.value = false
    }
  }

  return { email, code, error, sending, left, running, send }
}
