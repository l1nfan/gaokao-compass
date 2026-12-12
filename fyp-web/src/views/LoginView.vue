<template>
  <div class="login-page">
    <el-card class="login-card">
      <template #header>
        <div class="card-title">高考志愿辅助填报系统</div>
      </template>

      <template v-if="auth.isLoggedIn && auth.user?.mustChangePassword">
        <el-alert type="warning" show-icon :closable="false" style="margin-bottom:18px"
                  title="当前为临时密码，请先设置新密码，再重新登录。" />
        <ChangePassword required />
      </template>
      <el-tabs v-else v-model="activeTab">
        <!-- 登录 -->
        <el-tab-pane label="登录" name="login">
          <el-form :model="loginForm" label-width="70px" novalidate @submit.prevent="onLogin">
            <el-form-item label="邮箱">
              <el-input v-model.trim="loginForm.email" type="email" autocomplete="username" placeholder="请输入邮箱" />
            </el-form-item>
            <el-form-item label="密码">
              <el-input v-model="loginForm.password" type="password" autocomplete="current-password" show-password placeholder="请输入密码" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" native-type="submit" :loading="loading" style="width: 100%">登录</el-button>
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <!-- 注册 -->
        <el-tab-pane label="注册" name="register">
          <el-form :model="regForm" label-width="70px" novalidate @submit.prevent="onRegister">
            <el-form-item label="角色">
              <el-radio-group v-model="regForm.role">
                <el-radio value="STUDENT">考生</el-radio>
                <el-radio value="PARENT">家长</el-radio>
              </el-radio-group>
            </el-form-item>
            <el-form-item label="邮箱">
              <el-input v-model.trim="regForm.email" type="email" autocomplete="username" placeholder="请输入邮箱" />
            </el-form-item>
            <el-form-item label="验证码">
              <div class="captcha-row">
                <el-input v-model.trim="regForm.code" inputmode="numeric" autocomplete="one-time-code" placeholder="6 位数字" />
                <el-button :loading="registerSending" :disabled="registerCountdown > 0" @click="onSendRegisterCode">
                  {{ registerCountdown > 0 ? `${registerCountdown}s 后重发` : '获取验证码' }}
                </el-button>
              </div>
            </el-form-item>
            <el-form-item label="密码">
              <el-input v-model="regForm.password" type="password" autocomplete="new-password" show-password placeholder="6-32 位" />
            </el-form-item>
            <el-form-item label="确认密码">
              <el-input v-model="regForm.confirmPassword" type="password" autocomplete="new-password" show-password placeholder="请再次输入密码" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" native-type="submit" :loading="loading" style="width: 100%">注册</el-button>
            </el-form-item>
          </el-form>
          <div class="hint">用户名自动生成，登录后可修改。</div>
        </el-tab-pane>

        <!-- 找回密码 -->
        <el-tab-pane label="找回密码" name="reset">
          <el-form :model="resetForm" label-width="70px" novalidate @submit.prevent="onReset">
            <el-form-item label="邮箱">
              <el-input v-model.trim="resetForm.email" type="email" autocomplete="username" placeholder="请输入注册邮箱" />
            </el-form-item>
            <el-form-item label="验证码">
              <div class="captcha-row">
                <el-input v-model.trim="resetForm.code" inputmode="numeric" autocomplete="one-time-code" placeholder="6 位数字" />
                <el-button :loading="resetSending" :disabled="resetCountdown > 0" @click="onSendResetCode">
                  {{ resetCountdown > 0 ? `${resetCountdown}s 后重发` : '获取验证码' }}
                </el-button>
              </div>
            </el-form-item>
            <el-form-item label="新密码">
              <el-input v-model="resetForm.newPassword" type="password" autocomplete="new-password" show-password placeholder="6-32 位" />
            </el-form-item>
            <el-form-item label="确认密码">
              <el-input v-model="resetForm.confirmPassword" type="password" autocomplete="new-password" show-password placeholder="请再次输入新密码" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" native-type="submit" :loading="loading" style="width: 100%">重置密码</el-button>
            </el-form-item>
          </el-form>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup>
import { ref, reactive, onUnmounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import ChangePassword from '../components/ChangePassword.vue'
import * as authApi from '../api/auth'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()

const activeTab = ref(route.query.tab === 'register' ? 'register' : 'login')
const loading = ref(false)
const registerSending = ref(false)
const resetSending = ref(false)
const registerCountdown = ref(0)
const resetCountdown = ref(0)
const registerTimer = ref(null)
const resetTimer = ref(null)

const loginForm = reactive({ email: '', password: '' })
const regForm = reactive({ role: 'STUDENT', email: '', code: '', password: '', confirmPassword: '' })
const resetForm = reactive({ email: '', code: '', newPassword: '', confirmPassword: '' })

const ROLE_HOME = {
  STUDENT: '/student',
  PARENT: '/parent',
  ADMIN: '/admin'
}

function validEmail(value) {
  if (/^[^\s@]+@[^\s@]+$/.test(value) && value.length <= 100) return true
  ElMessage.warning('请输入正确的邮箱地址')
  return false
}

function showLogin(email) {
  loginForm.email = email
  loginForm.password = ''
  activeTab.value = 'login'
}

async function onLogin() {
  if (loading.value || !validEmail(loginForm.email)) return
  if (!loginForm.password) {
    ElMessage.warning('请输入密码')
    return
  }
  loading.value = true
  try {
    const user = await auth.login({ ...loginForm })
    loginForm.password = ''
    if (user.mustChangePassword) return
    ElMessage.success('登录成功')
    // 仅允许站内路径回跳，避免 login?redirect=外部地址 造成开放重定向
    const redirect = route.query.redirect
    const target = (typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//'))
      ? redirect
      : (ROLE_HOME[user.role] || '/')
    router.replace(target)
  } finally {
    loading.value = false
  }
}

async function onRegister() {
  if (loading.value || !validEmail(regForm.email)) return
  if (!regForm.password || !regForm.confirmPassword) {
    ElMessage.warning('请填写密码和确认密码')
    return
  }
  if (regForm.password.length < 6 || regForm.password.length > 32) {
    ElMessage.warning('密码长度需在 6-32 位之间')
    return
  }
  if (regForm.password !== regForm.confirmPassword) {
    ElMessage.warning('两次输入的密码不一致，请重新输入')
    return
  }
  if (!regForm.code) {
    ElMessage.warning('请填写邮箱验证码')
    return
  }
  loading.value = true
  try {
    const { confirmPassword, ...payload } = regForm
    await auth.register(payload)
    ElMessage.success('注册成功，请登录')
    showLogin(payload.email)
    regForm.password = ''
    regForm.confirmPassword = ''
    regForm.code = ''
  } finally {
    loading.value = false
  }
}

function startCountdown(refValue, timerRef) {
  refValue.value = 60
  clearInterval(timerRef.value)
  timerRef.value = setInterval(() => {
    if (refValue.value <= 1) {
      clearInterval(timerRef.value)
      refValue.value = 0
    } else {
      refValue.value -= 1
    }
  }, 1000)
}

async function onSendRegisterCode() {
  if (!validEmail(regForm.email)) return
  registerSending.value = true
  try {
    const data = await authApi.sendEmailCode(regForm.email, 'REGISTER')
    if (data.mock) {
      regForm.code = data.code
      ElMessage.success(`演示模式，验证码已填入：${data.code}（${data.expireSeconds} 秒内有效）`)
    } else {
      ElMessage.success('验证码已发送到邮箱，请查收')
    }
    startCountdown(registerCountdown, registerTimer)
  } finally {
    registerSending.value = false
  }
}

async function onSendResetCode() {
  if (!validEmail(resetForm.email)) return
  resetSending.value = true
  try {
    const data = await authApi.sendEmailCode(resetForm.email, 'RESET')
    if (data.mock) {
      resetForm.code = data.code
      ElMessage.success(`演示模式，验证码已填入：${data.code}（${data.expireSeconds} 秒内有效）`)
    } else {
      ElMessage.success('验证码已发送，请查收')
    }
    startCountdown(resetCountdown, resetTimer)
  } finally {
    resetSending.value = false
  }
}

async function onReset() {
  const { email, code, newPassword, confirmPassword } = resetForm
  if (loading.value || !validEmail(email)) return
  if (!code || !newPassword || !confirmPassword) {
    ElMessage.warning('请填写验证码、新密码和确认密码')
    return
  }
  if (newPassword !== confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致，请重新输入')
    return
  }
  loading.value = true
  try {
    await authApi.resetPassword({ email, code, newPassword })
    ElMessage.success('密码已重置，请用新密码登录')
    showLogin(email)
    resetForm.newPassword = ''
    resetForm.confirmPassword = ''
    resetForm.code = ''
  } finally {
    loading.value = false
  }
}

onUnmounted(() => {
  clearInterval(registerTimer.value)
  clearInterval(resetTimer.value)
})
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #f5f7fa;
}
.login-card {
  width: min(420px, calc(100% - 24px));
}
.card-title {
  font-size: 18px;
  font-weight: 500;
  text-align: center;
}
.captcha-row {
  display: flex;
  gap: 8px;
  width: 100%;
}
.captcha-row .el-input {
  min-width: 0;
}
.hint {
  color: #909399;
  font-size: 12px;
  text-align: center;
}
</style>
