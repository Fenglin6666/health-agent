import { computed, onUnmounted, ref } from 'vue'

/**
 * 重发倒计时。注册与忘记密码两个页面共用一个，不各写一份计时器。
 *
 * @param seconds 冷却秒数，与服务端 60 秒的重发窗口对齐
 */
export function useCountdown(seconds = 60) {
  const left = ref(0)
  let timer: number | undefined

  function clear(): void {
    if (timer !== undefined) {
      window.clearInterval(timer)
      timer = undefined
    }
  }

  function start(): void {
    clear()
    left.value = seconds
    timer = window.setInterval(() => {
      left.value -= 1
      if (left.value <= 0) clear()
    }, 1000)
  }

  // 页面切走时停掉，否则回到页面会看到一串还在跑的定时器
  onUnmounted(clear)

  return { left, running: computed(() => left.value > 0), start }
}
