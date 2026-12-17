import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

/**
 * Vite 8 构建与本地开发代理配置
 * 1. 配置 @ 路径别名指向 src 目录；
 * 2. 本地开发将 /tpcm 请求转发至后端 127.0.0.1:9919（兼容 SSE 流式透传）；
 * 3. 生产打包按基础依赖分包，提升浏览器缓存命中率。
 */
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    host: '0.0.0.0',
    port: 5173,
    proxy: {
      '/tpcm': {
        target: 'http://127.0.0.1:9919',
        changeOrigin: true
      }
    }
  },
  build: {
    target: 'es2022',
    chunkSizeWarningLimit: 1200,
    rolldownOptions: {
      output: {
        codeSplitting: {
          groups: [
            {
              name: 'vendor-vue',
              test: /[\\/]node_modules[\\/](vue|vue-router|pinia)[\\/]/
            },
            {
              name: 'vendor-element',
              test: /[\\/]node_modules[\\/](element-plus|@element-plus)[\\/]/
            },
            {
              name: 'vendor-crypto',
              test: /[\\/]node_modules[\\/](sm-crypto-v2|@noble|axios|@microsoft)[\\/]/
            }
          ]
        }
      }
    }
  }
})
