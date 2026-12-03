/**
 * 账号服务的四个动作：发码、注册、登录、重设密码、改密码。
 *
 * <p>基路径在 `http.ts` 里，收货地址那边也要用它。
 */

import { request, USER_BASE } from './http'

export type CodePurpose = 'register' | 'reset'

export interface IssuedToken {
  token: string
  expiresAt: string
}

export async function sendCode(email: string, purpose: CodePurpose): Promise<void> {
  await request<{ status: string }>(USER_BASE, '/auth/code', {
    method: 'POST',
    body: JSON.stringify({ email, purpose }),
  })
}

export function register(email: string, code: string, password: string): Promise<IssuedToken> {
  return request<IssuedToken>(USER_BASE, '/auth/register', {
    method: 'POST',
    body: JSON.stringify({ email, code, password }),
  })
}

export function login(email: string, password: string): Promise<IssuedToken> {
  return request<IssuedToken>(USER_BASE, '/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email, password }),
  })
}

export async function logout(): Promise<void> {
  await request<void>(USER_BASE, '/auth/logout', { method: 'POST' })
}

export async function resetPassword(email: string, code: string, password: string): Promise<void> {
  await request<{ status: string }>(USER_BASE, '/auth/reset', {
    method: 'POST',
    body: JSON.stringify({ email, code, password }),
  })
}

/**
 * 用旧密码换新密码，当场拿到一枚新令牌——所以改完不用重新登录。
 *
 * <p>旧密码错是 **400**（服务端特意不归 401）：那说明请求本身是登录着的，
 * 错的只是表单里一格。若归 401，请求层的统一出口会把它当成令牌失效，输错一个字就被登出。
 */
export function changePassword(oldPassword: string, newPassword: string): Promise<IssuedToken> {
  return request<IssuedToken>(USER_BASE, '/auth/password', {
    method: 'POST',
    body: JSON.stringify({ oldPassword, newPassword }),
  })
}
