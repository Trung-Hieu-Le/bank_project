import { fileURLToPath, URL } from 'node:url'
import tailwindcss from '@tailwindcss/vite'
import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

// Dev: proxy /api -> bank-core để không cần CORS. Địa chỉ backend lấy từ biến môi trường.
export default defineConfig({
  plugins: [vue(), tailwindcss()],
  resolve: { alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) } },
  server: {
    proxy: {
      '/ws': { target: process.env.VITE_BACKEND_URL ?? 'http://localhost:8080', ws: true },
      '/api': {
        target: process.env.VITE_BACKEND_URL ?? 'http://localhost:8080',
        rewrite: (path) => path.replace(/^\/api/, ''),
      },
    },
  },
})
