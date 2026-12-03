import { createRouter, createWebHistory } from 'vue-router'
import ChatPage from './views/ChatPage.vue'
import { token } from './api/http'

/** 不需要登录的页面。其余一律要令牌——这个应用不提供匿名使用（ADR-0014）。 */
const OPEN = new Set(['login', 'register', 'reset'])

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'chat', component: ChatPage },
    { path: '/me', name: 'me', component: () => import('./views/ProfileView.vue') },
    { path: '/login', name: 'login', component: () => import('./views/LoginView.vue') },
    { path: '/register', name: 'register', component: () => import('./views/RegisterView.vue') },
    { path: '/reset', name: 'reset', component: () => import('./views/ResetView.vue') },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

/**
 * 登录守卫。拦截点放在这里而不是每个页面里：散在页面里迟早漏一个，
 * 而漏掉的那个就是登录墙上的洞。
 */
router.beforeEach((to) => {
  if (OPEN.has(String(to.name)) || token.value) {
    return true
  }
  // 记住原来想去哪，登录完直接送过去，不用再点一次。回跳前登录页会再过一道 safeRedirect
  return { name: 'login', query: { redirect: to.fullPath } }
})
