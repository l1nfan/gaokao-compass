import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import * as authApi from '../api/auth'

const TOKEN_KEY = 'token'
const USER_KEY = 'user'

export const useAuthStore = defineStore('auth', () => {
  const token = ref(localStorage.getItem(TOKEN_KEY) || '')
  const user = ref(null)

  const isLoggedIn = computed(() => !!token.value)
  const role = computed(() => user.value?.role || '')

  // 从旧缓存恢复和收到接口响应时都只保留当前 UserVO 的字段。
  function saveUser({ id, role, username, email, profile, mustChangePassword }) {
    user.value = { id, role, username, email, profile, mustChangePassword }
    localStorage.setItem(USER_KEY, JSON.stringify(user.value))
  }

  const cachedUser = localStorage.getItem(USER_KEY)
  if (cachedUser) {
    try {
      saveUser(JSON.parse(cachedUser))
    } catch {
      clearSession()
    }
  }

  function save(t, u) {
    token.value = t
    localStorage.setItem(TOKEN_KEY, t)
    saveUser(u)
  }

  async function login(credentials) {
    const data = await authApi.login(credentials)
    save(data.token, data.user)
    return data.user
  }

  async function register(payload) {
    return authApi.register(payload)
  }

  async function updateCurrentUser(request) {
    const currentToken = token.value
    // 请求拦截器从本地存储取令牌，其他标签页切换账号后不能误改新用户的信息。
    if (!currentToken || localStorage.getItem(TOKEN_KEY) !== currentToken) return
    const me = await request()
    if (token.value !== currentToken || localStorage.getItem(TOKEN_KEY) !== currentToken) return
    saveUser(me)
    return me
  }

  function refreshMe() {
    return updateCurrentUser(authApi.getMe)
  }

  function changeUsername(username) {
    return updateCurrentUser(() => authApi.changeUsername(username))
  }

  async function logout() {
    try {
      await authApi.logout()
    } catch (e) {
      // token 已失效时忽略
    }
    clearSession()
  }

  function clearSession() {
    token.value = ''
    user.value = null
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
  }

  return { token, user, isLoggedIn, role, login, register, refreshMe, changeUsername, logout, save, clearSession }
})
