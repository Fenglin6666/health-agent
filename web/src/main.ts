import { createApp } from 'vue'
import App from './App.vue'
import { router } from './router'
import { setUnauthorizedHandler } from './api/http'
import './style.css'

// 令牌不作数时统一回到登录页，并说明原因——散在各处处理迟早漏一个
setUnauthorizedHandler(() => {
  void router.replace({ name: 'login', query: { reason: 'expired' } })
})

createApp(App).use(router).mount('#app')
