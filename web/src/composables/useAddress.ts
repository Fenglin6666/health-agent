import { ref } from 'vue'
import { EMPTY_ADDRESS, readAddress, saveAddress, type Address } from '../api/account'

/**
 * 个人页上那张"收货地址"表单的状态。
 *
 * <p>表单本身就是草稿：输入时只改 `draft`，点保存才写库，写完用服务端返回的值覆盖草稿
 * ——服务端会 trim 与规范化，本地那份可能和库里不一样。
 */
export function useAddress() {
  const draft = ref<Address>({ ...EMPTY_ADDRESS })
  const loading = ref(false)
  const saving = ref(false)
  const error = ref('')
  const notice = ref('')
  /** 库里有没有一条：决定按钮写"保存"还是"更新"，也决定要不要说"还没有填写" */
  const exists = ref(false)

  async function load(): Promise<void> {
    loading.value = true
    error.value = ''
    notice.value = ''
    try {
      const found = await readAddress()
      exists.value = found !== null
      // 没填过就留在空表单上，不报错——他要做的正是填它
      draft.value = found ?? { ...EMPTY_ADDRESS }
    } catch (e) {
      error.value = (e as Error).message
    } finally {
      loading.value = false
    }
  }

  async function save(): Promise<boolean> {
    if (saving.value) return false
    saving.value = true
    error.value = ''
    notice.value = ''
    try {
      draft.value = await saveAddress(draft.value)
      exists.value = true
      notice.value = '已保存'
      return true
    } catch (e) {
      error.value = (e as Error).message
      return false
    } finally {
      saving.value = false
    }
  }

  return { draft, exists, loading, saving, error, notice, load, save }
}
