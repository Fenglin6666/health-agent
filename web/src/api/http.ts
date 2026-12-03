/**
 * 请求层：令牌、`Authorization` 头、错误体解析、401 统一出口。
 *
 * <p>所有走 HTTP 的地方都经过这里——组件里不直接 fetch，也不各自拼头。
 */

import { ref } from 'vue'

const TOKEN_KEY = 'ha.token'

function read(key: string): string {
  try {
    return localStorage.getItem(key) ?? ''
  } catch {
    // 隐私模式下 localStorage 会抛异常，退化成"这次登录只活到刷新"
    return ''
  }
}

/** 当前令牌。放 ref 是为了让页面能对"登录 / 未登录"做出反应。 */
export const token = ref(read(TOKEN_KEY))

export function setToken(value: string): void {
  token.value = value
  try {
    if (value) localStorage.setItem(TOKEN_KEY, value)
    else localStorage.removeItem(TOKEN_KEY)
  } catch {
    // 同上：存不下就只留内存
  }
}

/** 主服务与账号服务的错误体是同一套三字段。 */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code: number = 0,
    readonly retryable: boolean = false,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

type UnauthorizedHandler = () => void
let onUnauthorized: UnauthorizedHandler = () => {}

/**
 * 账号服务（:8082）的基路径。它路由平铺在根上，不带 `/api/v1` 前缀。
 *
 * <p>开发期走 Vite 代理；线上要有一条同名反代把这条路径转给 8082。
 */
export const USER_BASE = import.meta.env.DEV ? '/user-api' : '/functions/v1/user'

/** 注册"令牌不被承认"时的处理。只该在启动时注册一次。 */
export function setUnauthorizedHandler(fn: UnauthorizedHandler): void {
  onUnauthorized = fn
}

/**
 * 令牌不作数时的**唯一出口**：抹掉它，再通知外面（一般送回登录页）。
 *
 * <p>普通请求和 SSE 都走这里。散开写一次，就会有一个人被留在报错页上——
 * 他手里那枚令牌已经死了，界面却还在假装登录着。
 */
export function endSession(): void {
  setToken('')
  onUnauthorized()
}

/** 带上令牌的请求头。流式请求也要用它，否则匿名与登录会走成两条路。 */
export function authHeaders(extra: Record<string, string> = {}): Record<string, string> {
  const headers: Record<string, string> = { ...extra }
  if (token.value) headers.Authorization = `Bearer ${token.value}`
  return headers
}

/**
 * 发一个请求并解析 JSON。
 *
 * <p>401 分两种：**发过令牌**却被打回，说明这枚令牌已经不作数（被挤掉或过期），
 * 交给统一出口把人送回登录页；没发令牌的 401 是"密码错了"这类业务失败，原样抛给表单。
 */
export async function request<T>(base: string, path: string, init: RequestInit = {}): Promise<T> {
  const headers = authHeaders(
    init.body ? { 'Content-Type': 'application/json' } : {},
  )
  const res = await fetch(`${base}${path}`, { ...init, headers })

  if (!res.ok) {
    const err = await toError(res)
    if (res.status === 401 && token.value) {
      endSession()
    }
    throw err
  }
  if (res.status === 204) return undefined as T
  return (await res.json()) as T
}

async function toError(res: Response): Promise<ApiError> {
  try {
    const body = await res.json() as { message?: string; code?: number; retryable?: boolean }
    return new ApiError(body.message || `请求失败：${res.status}`, res.status,
      body.code ?? 0, body.retryable ?? false)
  } catch {
    return new ApiError(`请求失败：${res.status}`, res.status)
  }
}
