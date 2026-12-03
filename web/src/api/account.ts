/**
 * 账号自己的东西——目前只有收货地址。
 *
 * <p>改密码不在这里：它要换令牌，归 `auth.ts`。这里没有账号入参，
 * 服务端只认 `Authorization`，所以拿不到别人的地址。
 */

import { ApiError, request, USER_BASE } from './http'

export interface Address {
  recipient: string
  phone: string
  region: string
  detail: string
}

export const EMPTY_ADDRESS: Address = { recipient: '', phone: '', region: '', detail: '' }

/**
 * 读收货地址。**还没填过时服务端回 404**，那不是失败，是空表单。
 *
 * <p>把它当错误处理的话，新用户一进个人页就看到一条红字，写着"还没有填写收货地址"，
 * 可他要做的正是填它。
 */
export async function readAddress(): Promise<Address | null> {
  try {
    return await request<Address>(USER_BASE, '/me/address')
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) return null
    throw e
  }
}

/** 存或改：同一账号第二次保存是覆盖，所以只有 PUT，没有新增。 */
export function saveAddress(address: Address): Promise<Address> {
  return request<Address>(USER_BASE, '/me/address', {
    method: 'PUT',
    body: JSON.stringify(address),
  })
}
