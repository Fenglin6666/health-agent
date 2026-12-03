import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      // 账号服务是独立进程，路径前缀也独立——两段前缀让"这条请求归谁"一眼可见
      '/user-api': {
        target: 'http://localhost:8082',
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/user-api/, ''),
      },
    },
  },
  preview: {
    port: 4173,
    proxy: {
      '/functions/v1/app': {
        target: 'http://localhost:8080',
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/functions\/v1\/app/, '/api'),
      },
    },
  },
})
