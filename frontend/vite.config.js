import { fileURLToPath, URL } from 'node:url'

import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

/**
 * PHASE 5-A：Vite 配置。
 *
 * 代理说明（本阶段核心联调通道）：
 * - 开发服务器只监听 127.0.0.1:5173，浏览器访问 http://127.0.0.1:5173/；
 * - 浏览器发出的 /api/* 请求由 Vite 转发到 Java Spring Boot（http://127.0.0.1:8080），
 *   因此前端与后端在浏览器侧同源，不需要给 Java/Python 增加任何 CORS 配置；
 * - 浏览器不直接访问 Python 内部服务（127.0.0.1:8001），该端口只由 Java 调用。
 */
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: false,
        ws: false
      }
    }
  },
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    sourcemap: false
  }
})
