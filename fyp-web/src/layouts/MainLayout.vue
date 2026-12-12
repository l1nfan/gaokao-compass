<template>
  <el-container class="layout">
    <el-header class="header">
      <div class="brand">高考志愿辅助填报系统</div>
      <el-menu :default-active="activeMenu" mode="horizontal" router class="menu">
        <el-menu-item v-for="item in menus" :key="item.path" :index="item.path">
          {{ item.label }}
        </el-menu-item>
      </el-menu>
      <div class="user-area">
        <el-tag size="small" :type="roleTagType">{{ roleLabel }}</el-tag>
        <template v-if="auth.isLoggedIn">
          <span class="username" :title="auth.user?.username">{{ auth.user?.username }}</span>
          <ChangeUsername link />
          <el-button link type="primary" @click="passwordVisible = true">修改密码</el-button>
          <el-button link type="primary" @click="onLogout">退出</el-button>
        </template>
        <template v-else>
          <el-button type="primary" size="small" @click="goLogin">登录</el-button>
          <el-button size="small" @click="goRegister">注册</el-button>
        </template>
      </div>
    </el-header>

    <el-main class="main">
      <el-alert v-if="notice" :title="notice" type="info" show-icon closable
                class="notice" @close="dismissNotice" />
      <router-view />
    </el-main>

    <el-dialog v-model="passwordVisible" title="修改密码" width="min(420px, 95vw)" destroy-on-close>
      <ChangePassword @cancel="passwordVisible = false" />
    </el-dialog>
  </el-container>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import ChangePassword from '../components/ChangePassword.vue'
import ChangeUsername from '../components/ChangeUsername.vue'
import { useAuthStore } from '../stores/auth'
import { getNotice } from '../api/data'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const ROLE_LABEL = { STUDENT: '考生', PARENT: '家长', ADMIN: '管理员' }

// 各角色可见菜单：家长只读、考生可填报、管理员管后台
const MENUS = {
  STUDENT: [
    { path: '/student', label: '我的档案' },
    { path: '/universities', label: '院校查询' },
    { path: '/majors', label: '专业查询' },
    { path: '/scores', label: '录取检索' },
    { path: '/ranking', label: '一分一段' },
    { path: '/volunteer', label: '志愿填报' },
    { path: '/recommend', label: '智能推荐' },
    { path: '/plans', label: '方案评估' }
  ],
  PARENT: [
    { path: '/parent', label: '绑定的考生' },
    { path: '/universities', label: '院校查询' },
    { path: '/majors', label: '专业查询' },
    { path: '/scores', label: '录取检索' },
    { path: '/ranking', label: '一分一段' },
    { path: '/volunteer', label: '志愿填报' },
    { path: '/recommend', label: '智能推荐' },
    { path: '/plans', label: '方案评估' }
  ],
  ADMIN: [
    { path: '/admin', label: '管理后台' },
    { path: '/universities', label: '院校查询' },
    { path: '/majors', label: '专业查询' },
    { path: '/scores', label: '录取检索' },
    { path: '/ranking', label: '一分一段' },
    { path: '/check', label: '服务自检' }
  ],
  // 游客菜单：公共查询可直接用；志愿填报/推荐/方案评估点击后由路由守卫提示登录/注册
  GUEST: [
    { path: '/student', label: '我的档案' },
    { path: '/universities', label: '院校查询' },
    { path: '/majors', label: '专业查询' },
    { path: '/scores', label: '录取检索' },
    { path: '/ranking', label: '一分一段' },
    { path: '/volunteer', label: '志愿填报' },
    { path: '/recommend', label: '智能推荐' },
    { path: '/plans', label: '方案评估' }
  ]
}

const menus = computed(() => (auth.isLoggedIn ? MENUS[auth.role] : MENUS.GUEST) || [])
const roleLabel = computed(() => ROLE_LABEL[auth.role] || '游客')
const roleTagType = computed(() => ({ STUDENT: 'primary', PARENT: 'success', ADMIN: 'warning' }[auth.role] || 'info'))
const activeMenu = computed(() => {
  if (route.path.startsWith('/universities')) return '/universities'
  if (route.path.startsWith('/majors')) return '/majors'
  return route.path
})

const notice = ref('')
const passwordVisible = ref(false)

async function loadNotice() {
  try {
    const data = await getNotice()
    const text = data?.notice || ''
    if (text && localStorage.getItem('dismissedNotice') !== text) {
      notice.value = text
    }
  } catch (e) {
    // 公告加载失败不影响页面使用
  }
}

function dismissNotice() {
  localStorage.setItem('dismissedNotice', notice.value)
  notice.value = ''
}

async function onLogout() {
  await auth.logout()
  ElMessage.success('已退出登录')
  router.replace('/login')
}

function goLogin() {
  router.push({ path: '/login', query: { redirect: route.fullPath } })
}

function goRegister() {
  router.push({ path: '/login', query: { tab: 'register', redirect: route.fullPath } })
}

onMounted(() => {
  if (auth.isLoggedIn) {
    loadNotice()
  }
})
</script>

<style scoped>
.layout {
  height: 100vh;
}
.header {
  display: flex;
  align-items: center;
  gap: 24px;
  background: #fff;
  border-bottom: 1px solid #e4e7ed;
}
.brand {
  font-size: 16px;
  font-weight: 500;
  white-space: nowrap;
}
.menu {
  flex: 1;
  min-width: 0;
  border-bottom: none;
}
.user-area {
  display: flex;
  align-items: center;
  gap: 10px;
}
.user-area :deep(.el-button + .el-button) {
  margin-left: 0;
}
.username {
  max-width: 9em;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: #606266;
  font-size: 14px;
}
@media (max-width: 760px) {
  .header {
    height: auto;
    display: grid;
    grid-template-columns: auto minmax(0, 1fr);
    gap: 0 10px;
    padding: 0 12px 10px;
  }
  .user-area {
    grid-column: 1 / -1;
    justify-content: flex-end;
    gap: 6px;
    min-width: 0;
  }
  .username {
    margin-right: auto;
  }
}
.main {
  background: #f5f7fa;
  padding: 24px;
}
.notice {
  margin-bottom: 12px;
}
</style>
