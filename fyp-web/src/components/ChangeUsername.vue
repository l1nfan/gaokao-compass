<template>
  <el-button type="primary" :link="link" :plain="!link" @click="open">修改用户名</el-button>
  <el-dialog v-model="visible" title="修改用户名" width="min(420px, 92vw)" append-to-body destroy-on-close
             :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <el-form label-position="top" @submit.prevent="submit">
      <el-form-item label="新用户名">
        <el-input v-model="name" autocomplete="nickname" placeholder="请输入新用户名"
                  maxlength="20" show-word-limit :disabled="saving" />
        <div class="hint">可使用 2–20 个汉字、英文字母、数字或下划线。</div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">确认修改</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'

defineProps({ link: Boolean })
const auth = useAuthStore()
const visible = ref(false)
const saving = ref(false)
const name = ref('')

function open() {
  name.value = auth.user?.username || ''
  visible.value = true
}

async function submit() {
  if (saving.value) return
  const username = name.value.trim()
  if (!/^[\u4e00-\u9fffA-Za-z0-9_]{2,20}$/.test(username)) {
    ElMessage.warning('用户名需为 2-20 个汉字、英文字母、数字或下划线')
    return
  }
  if (username === auth.user?.username) {
    visible.value = false
    return
  }
  saving.value = true
  try {
    if (await auth.changeUsername(username)) {
      ElMessage.success('用户名已修改')
      visible.value = false
    } else {
      ElMessage.warning('登录状态已变化，请刷新页面')
    }
  } catch {
    // HTTP 拦截器已显示错误，保留输入供用户修改。
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.hint {
  color: var(--el-text-color-secondary);
  font-size: 13px;
  line-height: 1.5;
  margin-top: 6px;
}
</style>
