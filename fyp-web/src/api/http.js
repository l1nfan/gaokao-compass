import axios from 'axios'
import { ElMessage } from 'element-plus'

const http = axios.create({
  baseURL: '/api',
  timeout: 15000
})

// 路由层注册过期处理器，避免 HTTP、登录状态与路由三者循环依赖。
let sessionExpired
export function onSessionExpired(handler) {
  sessionExpired = handler
}

function reportFailure(config, code, message) {
  if (code === 401) {
    const token = localStorage.getItem('token')
    // 过期请求晚到时不能注销后续登录的新账号，也不重复跳转和弹窗。
    if (!token || config?.headers?.Authorization !== `Bearer ${token}`) return
    sessionExpired?.(config.url)
  }
  ElMessage.error(message)
}

// 请求拦截：注入当前登录凭证
http.interceptors.request.use((config) => {
  const token = localStorage.getItem('token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

// 响应拦截：统一处理后端 Result 结构 { code, message, data }
http.interceptors.response.use(
  async (response) => {
    let body = response.data
    // 下载失败时后端也会返回业务 JSON，不能保存为 CSV / PDF。
    if (response.config && response.config.responseType === 'blob') {
      if (!body?.type?.includes('application/json')) return body
      body = JSON.parse(await body.text())
    }
    if (body && typeof body.code === 'number' && body.code !== 0) {
      const message = body.message || '请求失败'
      reportFailure(response.config, body.code, message)
      throw new Error(message)
    }
    return body ? body.data : body
  },
  (error) => {
    if (axios.isCancel(error)) return Promise.reject(error)
    const msg = error.response?.data?.message || error.message || '网络异常'
    reportFailure(error.config, error.response?.status, msg)
    return Promise.reject(error)
  }
)

export default http
