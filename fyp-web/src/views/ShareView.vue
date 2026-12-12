<template>
  <div class="share-page">
    <el-card class="share-card" v-loading="loading">
      <template #header>
        <div class="share-header">
          <div>
            <div class="share-title">{{ plan?.name || '志愿方案（只读分享）' }}</div>
            <div class="share-sub">只读分享 · 数据仅供参考，正式填报请以省考试院公布为准</div>
          </div>
          <el-button @click="onPrint">打印 / 另存为 PDF</el-button>
        </div>
      </template>

      <el-result v-if="error" icon="warning" title="分享内容不可用" :sub-title="error">
        <template #extra>
          <el-button type="primary" @click="goLogin">登录系统</el-button>
        </template>
      </el-result>

      <template v-else-if="plan">
        <el-alert type="info" :closable="false" show-icon class="share-note"
                  :title="plan.note || '该页面为方案只读分享，不含账号与联系方式'" />

        <PlanSummary :plan="plan" />
        <PlanItems :items="plan.items" />
      </template>

      <div class="share-footer">
        <span>高考志愿辅助填报系统 · 分享码 {{ code }}</span>
        <el-button link type="primary" @click="goLogin">登录后创建自己的方案</el-button>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import PlanSummary from '../components/PlanSummary.vue'
import PlanItems from '../components/PlanItems.vue'
import { computed, watch, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getSharedPlan } from '../api/recommend'

const route = useRoute()
const router = useRouter()
const code = computed(() => String(route.params.code || ''))
const plan = ref(null)
const error = ref('')
const loading = ref(true)

let sequence = 0
async function load() {
  const seq = ++sequence
  loading.value = true
  error.value = ''
  plan.value = null
  try {
    const result = await getSharedPlan(code.value)
    if (seq !== sequence) return
    plan.value = result
    document.title = `${plan.value?.name || '志愿方案'} · 只读分享`
  } catch (e) {
    if (seq !== sequence) return
    error.value = e?.message ? String(e.message) : '分享码无效或分享已取消'
  } finally {
    if (seq === sequence) loading.value = false
  }
}

function onPrint() {
  window.print()
}

function goLogin() {
  router.push('/login')
}

watch(code, load, { immediate: true })
</script>

<style scoped>
.share-page {
  min-height: 100vh;
  background: #f5f7fa;
  padding: 28px;
}
.share-card {
  max-width: 1280px;
  margin: 0 auto;
}
.share-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.share-title {
  font-size: 18px;
  font-weight: 500;
}
.share-sub {
  color: #909399;
  font-size: 12px;
  margin-top: 4px;
}
.share-note {
  margin-bottom: 12px;
}
.share-footer {
  margin-top: 20px;
  display: flex;
  justify-content: space-between;
  color: #909399;
  font-size: 12px;
}
@media print {
  .share-page {
    padding: 0;
    background: #fff;
  }
  .share-header .el-button,
  .share-footer .el-button {
    display: none;
  }
}
</style>
