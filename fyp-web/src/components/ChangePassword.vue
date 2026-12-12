<template>
  <el-form :model="form" label-width="90px" @submit.prevent="change">
    <el-form-item :label="required ? '临时密码' : '原密码'">
      <el-input v-model="form.oldPassword" type="password" autocomplete="current-password" show-password placeholder="请输入当前密码" />
    </el-form-item>
    <el-form-item label="新密码">
      <el-input v-model="form.newPassword" type="password" autocomplete="new-password" show-password placeholder="6-32 位" />
    </el-form-item>
    <el-form-item label="确认新密码">
      <el-input v-model="form.confirmPassword" type="password" autocomplete="new-password" show-password placeholder="请再次输入新密码" />
    </el-form-item>
    <div style="display:flex; justify-content:flex-end">
      <el-button :disabled="saving" @click="required ? logout() : emit('cancel')">{{ required ? '退出登录' : '取消' }}</el-button>
      <el-button type="primary" native-type="submit" :loading="saving">确认修改</el-button>
    </div>
  </el-form>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { changePassword } from '../api/auth'

defineProps({ required: Boolean })
const emit = defineEmits(['cancel'])
const auth = useAuthStore()
const router = useRouter()
const saving = ref(false)
const form = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

async function logout() {
  await auth.logout()
  router.replace('/login')
}

async function change() {
  if (saving.value) return
  const { oldPassword, newPassword, confirmPassword } = form
  if (!oldPassword || newPassword.length < 6 || newPassword.length > 32) {
    return ElMessage.warning('请填写当前密码和 6–32 位新密码')
  }
  if (newPassword === oldPassword) return ElMessage.warning('新密码需与当前密码不同')
  if (newPassword !== confirmPassword) return ElMessage.warning('两次输入的新密码不一致')
  saving.value = true
  try {
    await changePassword({ oldPassword, newPassword })
    auth.clearSession()
    ElMessage.success('密码已修改，请使用新密码重新登录')
    router.replace('/login')
  } finally {
    saving.value = false
  }
}
</script>
