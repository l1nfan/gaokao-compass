import { createRouter, createWebHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { onSessionExpired } from '../api/http'

import MainLayout from '../layouts/MainLayout.vue'
import LoginView from '../views/LoginView.vue'

// 页面按路由懒加载，首屏只加载登录页/布局，管理后台（含 ECharts）等按需加载
const StudentView = () => import('../views/StudentView.vue')
const ParentView = () => import('../views/ParentView.vue')
const AdminView = () => import('../views/AdminView.vue')
const HomeView = () => import('../views/HomeView.vue')
const UniversityListView = () => import('../views/UniversityListView.vue')
const UniversityDetailView = () => import('../views/UniversityDetailView.vue')
const MajorListView = () => import('../views/MajorListView.vue')
const MajorDetailView = () => import('../views/MajorDetailView.vue')
const ScoreSearchView = () => import('../views/ScoreSearchView.vue')
const RankingView = () => import('../views/RankingView.vue')
const VolunteerView = () => import('../views/VolunteerView.vue')
const RecommendView = () => import('../views/RecommendView.vue')
const PlanManageView = () => import('../views/PlanManageView.vue')
const ShareView = () => import('../views/ShareView.vue')

const routes = [
  {
    path: '/login',
    name: 'login',
    component: LoginView,
    meta: { public: true }
  },
  {
    // 方案只读分享页：无需登录，凭分享码访问
    path: '/share/:code',
    name: 'share',
    component: ShareView,
    meta: { public: true }
  },
  {
    path: '/',
    component: MainLayout,
    // 游客默认进入院校查询；已登录用户进入对应角色首页
    redirect: () => {
      const auth = useAuthStore()
      return auth.isLoggedIn ? (ROLE_HOME[auth.role] || '/universities') : '/universities'
    },
    children: [
      {
        path: 'student',
        name: 'student',
        component: StudentView,
        meta: { guest: true, roles: ['STUDENT'] }
      },
      { path: 'parent', name: 'parent', component: ParentView, meta: { roles: ['PARENT'] } },
      { path: 'admin', name: 'admin', component: AdminView, meta: { roles: ['ADMIN'] } },
      { path: 'check', name: 'check', component: HomeView, meta: { roles: ['ADMIN'] } },
      {
        path: 'universities',
        name: 'universities',
        component: UniversityListView,
        meta: { public: true }
      },
      {
        path: 'universities/:id',
        name: 'universityDetail',
        component: UniversityDetailView,
        meta: { public: true }
      },
      {
        path: 'majors',
        name: 'majors',
        component: MajorListView,
        meta: { public: true }
      },
      {
        path: 'majors/detail',
        name: 'majorDetail',
        component: MajorDetailView,
        meta: { public: true }
      },
      {
        path: 'scores',
        name: 'scores',
        component: ScoreSearchView,
        meta: { public: true }
      },
      {
        path: 'ranking',
        name: 'ranking',
        component: RankingView,
        meta: { public: true }
      },
      {
        path: 'volunteer',
        name: 'volunteer',
        component: VolunteerView,
        meta: { guest: true, roles: ['STUDENT', 'PARENT'] }
      },
      {
        path: 'recommend',
        name: 'recommend',
        component: RecommendView,
        meta: { guest: true, roles: ['STUDENT', 'PARENT'] }
      },
      {
        path: 'plans',
        name: 'plans',
        component: PlanManageView,
        meta: { guest: true, roles: ['STUDENT', 'PARENT'] }
      }
    ]
  },
  // 未知路径兜底：先跳转首页，再由路由守卫按登录状态/角色重定向
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

const ROLE_HOME = { STUDENT: '/student', PARENT: '/parent', ADMIN: '/admin' }

const router = createRouter({
  history: createWebHistory(),
  routes
})

// 路由守卫：未登录跳登录页；已登录但角色不匹配时跳回本角色首页
onSessionExpired((url) => {
  const auth = useAuthStore()
  auth.clearSession()
  const current = router.currentRoute.value
  // 登录页守卫主动检查凭证时，交给本次导航完成跳转。
  if (current.path !== '/login' && url !== '/user/auth/me' && url !== '/user/auth/logout') {
    router.replace({ path: '/login', query: { redirect: current.fullPath } })
  }
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  if (auth.isLoggedIn && auth.user?.mustChangePassword && to.path !== '/login') return '/login'

  if (to.meta.public) {
    if (auth.isLoggedIn && to.path === '/login') {
      // 令牌可能已过期或在其他设备上注销，不能仅凭本地存储拒绝进入登录页。
      try {
        await auth.refreshMe()
      } catch {
        return true
      }
      if (!auth.isLoggedIn || auth.user?.mustChangePassword) return true
      return ROLE_HOME[auth.role] || '/student'
    }
    return true
  }

  if (!auth.isLoggedIn) {
    // 游客可进入“我的档案”占位页；其余需要登录/注册
    if (to.meta.guest) {
      return true
    }
    ElMessage.warning('请先登录或注册后使用该功能')
    return { path: '/login', query: { redirect: to.fullPath } }
  }

  const allow = to.meta.roles
  if (allow && !allow.includes(auth.role)) {
    ElMessage.warning('无权访问该页面')
    return ROLE_HOME[auth.role] || '/student'
  }
  return true
})

export default router
