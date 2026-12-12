import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

// 通过 ngrok / Cloudflare 等隧道暴露给外部好友联调时，需要两处适配：
// 1) Vite 6 默认只接受 localhost / IP 的 Host 头，隧道域名会被 403 拦掉，这里显式放行；
// 2) http-proxy 会把浏览器的 Origin 原样转发给网关，而网关 CORS 白名单只认 localhost:5173，
//    会返回 403 Invalid CORS request。页面和 /api 经同一个隧道，本来就是同源，
//    转发前去掉 Origin 即可，后端 CORS 配置保持严格不变。
const TUNNEL_HOSTS = ['.ngrok-free.app', '.ngrok-free.dev', '.ngrok.app', '.ngrok.io']

const apiProxy = {
  target: 'http://localhost:8080',
  changeOrigin: true,
  configure(proxy) {
    proxy.on('proxyReq', (proxyReq) => proxyReq.removeHeader('origin'))
  }
}

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    port: 5173,
    allowedHosts: TUNNEL_HOSTS,
    proxy: {
      // 所有 /api 请求转发到网关
      '/api': apiProxy
    }
  },
  // 生产构建产物同样可以经隧道演示（npm run build && npm run preview）
  preview: {
    port: 4173,
    proxy: {
      '/api': apiProxy
    }
  },
  build: {
    rollupOptions: {
      output: {
        // 第三方库单独拆包，避免全部打进入口 chunk；页面懒加载结构保持不变
        manualChunks(id) {
          if (!id.includes('node_modules')) return
          // 兼容 Windows 下的反斜杠路径
          const modulePath = id.replace(/\\/g, '/')
          if (modulePath.includes('node_modules/echarts/') || modulePath.includes('node_modules/zrender/')) {
            return 'echarts'
          }
          if (modulePath.includes('node_modules/element-plus/') || modulePath.includes('node_modules/@element-plus/')) {
            return 'element-plus'
          }
          if (
            modulePath.includes('node_modules/vue/') ||
            modulePath.includes('node_modules/vue-router/') ||
            modulePath.includes('node_modules/vue-demi/') ||
            modulePath.includes('node_modules/pinia/') ||
            modulePath.includes('node_modules/@vue/')
          ) {
            return 'vue-vendor'
          }
        }
      }
    }
  }
})
