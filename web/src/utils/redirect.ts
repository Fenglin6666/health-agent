/**
 * 登录后该回哪里。**只认站内路径**：`?redirect=` 是 URL 里带来的，属于不可信输入。
 *
 * <p>`//evil.com` 是协议相对地址（浏览器当成外部站点），`/\evil.com` 里的反斜杠也会被
 * 浏览器归一成斜杠。放过去的话，一条精心构造的登录链接就能把人送到钓鱼页面，
 * 而地址栏里是我们自己的域名——用户不会怀疑。
 *
 * <p>不放在 `router.ts` 里是为了避开循环引用：`router.ts` 要动态加载登录页，
 * 登录页又要用这个函数。
 */
export function safeRedirect(target: unknown): string {
  if (typeof target !== 'string') return '/'
  // 1. 必须是站内绝对路径：单个斜杠开头
  if (!target.startsWith('/') || target.startsWith('//') || target.startsWith('/\\')) return '/'
  // 2. 反斜杠会被浏览器归一成斜杠；协议前缀是外部地址的残影，一律不留
  if (target.includes('\\') || target.includes(':')) return '/'
  return target
}
