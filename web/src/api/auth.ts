/**
 * 账号服务的四个动作：发码、注册、登录、重设密码。
 *
 * <p>账号服务是独立进程（:8082），路由平铺在根上，不带 `/api/v1` 前缀。
 */

import { request } from './http'

/** 开发期走 Vite 代理；线上要有一个同名的反代把这条路径转给 8082。 */
const AUTH_BASE = import.meta.env.DEV ? '/user-api' : '/functions/v1/user'

export type CodePurpose = 'register' | 'reset'

export interface IssuedToken {
  token: string
  expiresAt: string
}

export async function sendCode(email: string, purpose: CodePurpose): Promise<void> {
  await request<{ status: string }>(AUTH_BASE, '/auth/code', {
    method: 'POST',
    body: JSON.stringify({ email, purpose }),
  })
}

export function register(email: string, code: string, password: string): Promise<IssuedToken> {
  return request<IssuedToken>(AUTH_BASE, '/auth/register', {
    method: 'POST',
    body: JSON.stringify({ email, code, password }),
  })
}

export function login(email: string, password: string): Promise<IssuedToken> {
  return request<IssuedToken>(AUTH_BASE, '/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email, password }),
  })
}

export async function logout(): Promise<void> {
  await request<void>(AUTH_BASE, '/auth/logout', { method: 'POST' })
}

export async function resetPassword(email: string, code: string, password: string): Promise<void> {
  await request<{ status: string }>(AUTH_BASE, '/auth/reset', {
    method: 'POST',
    body: JSON.stringify({ email, code, password }),
  })
}
