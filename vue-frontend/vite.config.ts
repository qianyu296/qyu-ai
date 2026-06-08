import { resolve } from 'node:path'
import tailwindcss from '@tailwindcss/vite'
import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [vue(), tailwindcss()],
  build: {
    chunkSizeWarningLimit: 1500,
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes('node_modules')) {
            return
          }

          const normalizedId = id.replace(/\\/g, '/')

          if (normalizedId.includes('/node_modules/@antv/')) {
            return 'vendor-antv'
          }

          if (
            normalizedId.includes('/node_modules/highlight.js/')
            || normalizedId.includes('/node_modules/katex/')
          ) {
            return 'vendor-highlight-math'
          }

          if (
            normalizedId.includes('/node_modules/marked/')
            || normalizedId.includes('/node_modules/dompurify/')
          ) {
            return 'vendor-markdown-core'
          }

          if (
            normalizedId.includes('/node_modules/vue/')
            || normalizedId.includes('/node_modules/vue-router/')
            || normalizedId.includes('/node_modules/pinia/')
            || normalizedId.includes('/node_modules/vue-i18n/')
          ) {
            return 'vendor-vue'
          }

          if (normalizedId.includes('/node_modules/radix-vue/')) {
            return 'vendor-radix'
          }
        },
      },
    },
  },
  resolve: {
    alias: {
      '@': resolve(__dirname, 'src'),
    },
  },
  server: {
    port: 5173,
    allowedHosts: ['www.yfxlab.top', 'yfxlab.top'],
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      '/openai': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
})
