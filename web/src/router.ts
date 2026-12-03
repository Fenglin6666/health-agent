import { createRouter, createWebHistory } from 'vue-router'
import ChatPage from './views/ChatPage.vue'

/**
 * 前端路由。对话页是默认页，登录相关的三张页面按需加载。
 *
 * <p>没有全局的"必须登录"守卫：匿名提问是这个产品的核心场景，
 * 急症的人不该被登录页挡住。需要登录的只有个人页（见 10）。
 */
export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'chat', component: ChatPage },
    { path: '/login', name: 'login', component: () => import('./views/LoginView.vue') },
    { path: '/register', name: 'register', component: () => import('./views/RegisterView.vue') },
    { path: '/reset', name: 'reset', component: () => import('./views/ResetView.vue') },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
