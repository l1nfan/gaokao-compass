<template>
  <div>
    <el-tabs v-model="activeTab">
      <el-tab-pane label="数据总览" name="overview">
        <el-row :gutter="16" class="stat-row">
          <el-col :span="4"><el-card shadow="hover"><div class="stat-num">{{ formatNum(stats.coverage?.schools) }}</div><div class="stat-label">院校数</div></el-card></el-col>
          <el-col :span="4"><el-card shadow="hover"><div class="stat-num">{{ formatNum(stats.tables?.university) }}</div><div class="stat-label">院校档案</div></el-card></el-col>
          <el-col :span="4"><el-card shadow="hover"><div class="stat-num">{{ formatNum(stats.tables?.enrollment_plan) }}</div><div class="stat-label">招生计划记录</div></el-card></el-col>
          <el-col :span="4"><el-card shadow="hover"><div class="stat-num">{{ formatNum(stats.tables?.major_admission_score) }}</div><div class="stat-label">专业录取记录</div></el-card></el-col>
          <el-col :span="4"><el-card shadow="hover"><div class="stat-num">{{ formatNum(stats.tables?.score_ranking) }}</div><div class="stat-label">一分一段记录</div></el-card></el-col>
          <el-col :span="4"><el-card shadow="hover"><div class="stat-num">{{ formatNum(stats.tables?.sys_user) }}</div><div class="stat-label">注册用户</div></el-card></el-col>
        </el-row>

        <el-card class="chart-card">
          <template #header>
            <div class="card-header">
              <span>历年录取与计划</span>
              <div class="toolbar">
                <el-select v-model="trendQuery.province" style="width: 110px" @change="loadTrend(true)">
                  <el-option v-for="p in trendProvinces" :key="p" :label="p" :value="p" />
                </el-select>
                <el-select v-model="trendQuery.category" style="width: 110px" @change="loadTrend()">
                  <el-option v-for="c in categoryOptions" :key="c" :label="c" :value="c" />
                </el-select>
                <el-button size="small" @click="loadTrend(true)">刷新</el-button>
              </div>
            </div>
          </template>
          <el-alert v-if="trend.historyMappingNote" type="warning" :closable="false" show-icon
                    :title="trend.historyMappingNote" class="mapping-note" />
          <div ref="chartRef" class="chart" v-loading="trendLoading"></div>
          <el-empty v-if="!trendLoading && !trend.years?.length" description="当前范围暂无趋势数据" :image-size="56" />
          <el-table v-else :data="trend.years" size="small" border class="mapping-note">
            <el-table-column prop="examYear" label="年份" width="72" />
            <el-table-column label="招生计划数" width="115">
              <template #default="{ row }">{{ row.planStatus === 'PARTIAL' ? '部分覆盖' : row.planTotal == null ? '缺失' : formatNum(row.planTotal) }}</template>
            </el-table-column>
            <el-table-column label="专业录取覆盖" min-width="190">
              <template #default="{ row }">{{ formatNum(row.schoolCount) }} 所院校 · {{ formatNum(row.recordCount) }} 条记录</template>
            </el-table-column>
            <el-table-column label="专业最低分均值" width="135">
              <template #default="{ row }">{{ row.avgScore ?? '—' }}</template>
            </el-table-column>
            <el-table-column label="专业录取数据说明" min-width="260">
              <template #default="{ row }">
                {{ row.recordCount === 0 ? '缺失' : coverageLabel(row.scoreStatus) }}{{ row.scoreNote ? ' · ' + row.scoreNote : '' }}
              </template>
            </el-table-column>
          </el-table>
          <el-alert type="info" :closable="false" show-icon
                    title="招生计划数（柱状，右轴）与专业最低分均值/本科批次控制线（折线，左轴）随年份变化。缺失数据留空，专业录取数据仅部分覆盖时不展示均值。" />
        </el-card>

        <el-card class="chart-card">
          <template #header>
            <span>招生计划数前十院校（{{ trendQuery.province }} · {{ trendQuery.category }} · {{ trend.latestYear || '—' }} 年招生计划数）</span>
          </template>
          <el-table :data="trend.topSchools || []" size="small" border>
            <el-table-column type="index" label="排名" width="70" />
            <el-table-column prop="schoolName" label="院校名称" min-width="220" />
            <el-table-column prop="planTotal" label="招生计划数" width="140" />
          </el-table>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="用户管理" name="users">
        <el-card>
          <div class="toolbar">
            <el-input v-model="userQuery.keyword" placeholder="用户名或邮箱" clearable
                      style="width: 220px" @keyup.enter="loadUsers" />
            <el-select v-model="userQuery.role" clearable placeholder="角色" style="width: 120px">
              <el-option label="考生" value="STUDENT" />
              <el-option label="家长" value="PARENT" />
              <el-option label="管理员" value="ADMIN" />
            </el-select>
            <el-button type="primary" @click="loadUsers">查询</el-button>
            <el-button @click="onResetUserQuery">重置</el-button>
            <span class="user-stats" v-if="userStats">
              共 {{ userStats.total }} 位用户（考生 {{ userStats.students }} / 家长 {{ userStats.parents }} /
              管理员 {{ userStats.admins }}，禁用 {{ userStats.disabled }}）
            </span>
          </div>
          <el-table :data="users" v-loading="userLoading" border stripe>
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="username" label="用户名" min-width="145" show-overflow-tooltip />
            <el-table-column prop="role" label="角色" width="100">
              <template #default="{ row }">
                <el-tag size="small" :type="row.role === 'ADMIN' ? 'warning' : row.role === 'PARENT' ? 'success' : 'primary'">
                  {{ roleLabel(row.role) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="email" label="邮箱" min-width="200" show-overflow-tooltip />
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-switch :disabled="row.id === auth.user?.id" :model-value="row.status === 1" @change="(v) => onToggleUser(row, v)" />
              </template>
            </el-table-column>
            <el-table-column prop="lastLoginTime" label="最后登录" width="180" />
            <el-table-column prop="createdAt" label="注册时间" width="180" />
            <el-table-column label="操作" width="130" fixed="right">
              <template #default="{ row }">
                <el-button link type="warning" :disabled="row.id === auth.user?.id" @click="onResetPassword(row)">重置密码</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pager">
            <el-pagination v-model:current-page="userQuery.page" v-model:page-size="userQuery.size"
                           :total="userTotal" :page-sizes="[10, 20, 50]" layout="total, sizes, prev, pager, next"
                           @current-change="loadUsers" @size-change="onUserSizeChange" />
          </div>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="参数配置" name="config">
        <el-card>
          <div class="toolbar">
            <el-button type="primary" :loading="savingConfig" @click="onSaveConfigs">保存全部配置</el-button>
            <el-button :disabled="savingConfig" @click="loadConfigs">刷新</el-button>
            <span class="user-stats">概率模型权重、冲稳保阈值、推荐数量等系统参数。</span>
          </div>
          <el-table :data="configs" border v-loading="savingConfig">
            <el-table-column prop="configKey" label="配置项" width="260" />
            <el-table-column label="配置值" min-width="220">
              <template #default="{ row }">
                <el-input v-if="row.configKey === 'system.notice'" v-model="row.configValue" size="small" maxlength="255" show-word-limit />
                <el-select v-else-if="configChoices[row.configKey]" v-model="row.configValue" size="small">
                  <el-option v-for="value in configChoices[row.configKey]" :key="value" :label="value" :value="value" />
                </el-select>
                <el-input-number v-else-if="configLimits[row.configKey]" :model-value="row.configValue === '' ? null : Number(row.configValue)"
                                 v-bind="configLimits[row.configKey]" controls-position="right" size="small"
                                 @update:model-value="v => row.configValue = v == null ? '' : String(v)" />
                <span v-else>{{ row.configValue }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="description" label="说明" min-width="240" />
            <el-table-column prop="updatedAt" label="更新时间" width="180" />
          </el-table>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="模型对照" name="backtest" lazy>
        <ModelComparison />
      </el-tab-pane>

      <el-tab-pane label="数据导入" name="import">
        <el-card>
          <el-row :gutter="16" class="stat-row">
            <el-col :span="8"><el-card shadow="hover"><div class="stat-num">{{ formatNum(importStatus.enrollmentPlan) }}</div><div class="stat-label">招生计划记录</div></el-card></el-col>
            <el-col :span="8"><el-card shadow="hover"><div class="stat-num">{{ formatNum(importStatus.majorScore) }}</div><div class="stat-label">专业录取记录</div></el-card></el-col>
            <el-col :span="8"><el-card shadow="hover"><div class="stat-num">{{ formatNum(importStatus.scoreRanking) }}</div><div class="stat-label">一分一段记录</div></el-card></el-col>
          </el-row>
          <el-alert type="success" :closable="false" show-icon
                    :title="`数据版本 ${importStatus.dataVersion || '未标记'} · 去重标记 ${importStatus.dedupEnabled ? '开启' : '关闭'} · 专业统计更新时间 ${formatDateTime(importStatus.majorStatsUpdatedAt)}`" />
          <div class="import-actions">
            <el-button type="primary" :loading="refreshing" @click="onRefreshMajorStats">重建专业聚合表（major_stats）</el-button>
            <el-button @click="loadImportStatus">刷新状态</el-button>
          </div>
          <p class="note">{{ importStatus.note }}</p>
        </el-card>
        <el-card class="chart-card">
          <template #header>
            <div class="card-header">
              <strong>各批次数据核对</strong>
              <div class="toolbar">
                <el-select v-model="auditQuery.province" aria-label="核对省份" style="width:110px">
                  <el-option v-for="p in provinces" :key="p" :value="p" />
                </el-select>
                <el-input-number v-model="auditQuery.examYear" aria-label="核对年份" :min="2000" :max="2100" :precision="0" />
              </div>
            </div>
          </template>
          <el-table v-loading="auditLoading" :data="auditRows" max-height="420" border stripe
                    empty-text="该省份、年份暂无覆盖记录">
            <el-table-column prop="category" label="科类" width="120" />
            <el-table-column prop="batch" label="批次" min-width="140" />
            <el-table-column v-for="(label, key) in datasets" :key="key" :label="label" min-width="150">
              <template #default="{ row }">
                <el-tooltip v-if="row[key]" :content="row[key].note || '覆盖范围待核验'">
                  <div>
                    {{ formatNum(row[key].recordCount) }} 条
                    <el-tag v-if="Number(row[key].incomplete)" type="warning" size="small">缺字段 {{ formatNum(row[key].incomplete) }}</el-tag>
                    <div class="scope-label">{{ coverageLabel(row[key].scopeStatus) }}</div>
                  </div>
                </el-tooltip>
                <span v-else class="scope-label">未收录</span>
              </template>
            </el-table-column>
            <el-table-column v-if="auditRows.some(row => row.control_line)" label="分类型控制线" width="135">
              <template #default="{ row }">{{ row.control_line ? formatNum(row.control_line.recordCount) + ' 条' : '—' }}</template>
            </el-table-column>
          </el-table>
          <p class="note">记录数按批次统计，覆盖状态按省份、年份、科类汇总。缺字段统计计划人数、录取或投档的最低分及位次、分段控制线，零投档除外。部分批次不单独发布分段表。</p>
        </el-card>
        <el-card class="chart-card">
          <template #header>最近导入与核验</template>
          <el-table :data="importStatus.imports || []" max-height="330" stripe empty-text="暂无导入记录">
            <el-table-column label="时间" width="180">
              <template #default="{ row }">{{ formatDateTime(row.importedAt) }}</template>
            </el-table-column>
            <el-table-column prop="note" label="来源及范围" min-width="270" />
            <el-table-column prop="rowCount" label="核验条数" width="100" />
            <el-table-column label="来源" width="120">
              <template #default="{ row }">
                <a v-if="/^https?:\/\//i.test(row.sourceUrl)" :href="row.sourceUrl" target="_blank" rel="noopener noreferrer">查看原件</a>
                <span v-else>本地核验</span>
              </template>
            </el-table-column>
            <el-table-column prop="sha256" label="SHA-256" width="142" show-overflow-tooltip />
          </el-table>
        </el-card>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup>
import ModelComparison from '../components/ModelComparison.vue'
import { provinces } from '../composables/useExamScope'
import { nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { init, use } from 'echarts/core'
import { BarChart, LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { formatDateTime } from '../utils/format'
import { maxScoreFor } from '../utils/score'
import { useAuthStore } from '../stores/auth'
import {
  getConfigs, getDataStats, getImportStatus, getBatchCoverage, getTrend, getTrendOptions, getUserStats, listUsers,
  refreshMajorStats, resetUserPassword, updateConfigs, updateUserStatus
} from '../api/admin'

use([BarChart, LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])
const trendProvinces = ref(provinces)
const categoryOptions = ref([])

const activeTab = ref('overview')
const chartRef = ref(null)
let chart = null

const stats = ref({ tables: {}, coverage: {} })
const trendQuery = reactive({ province: '广东', category: '物理类' })
const trend = ref({ years: [], topSchools: [] })
const trendLoading = ref(false)

const userStats = ref(null)
const users = ref([])
const userTotal = ref(0)
const userLoading = ref(false)
const userQuery = reactive({ keyword: '', role: '', page: 1, size: 10 })
const auth = useAuthStore()
watch(() => auth.user?.username, name => {
  if (name) loadUsers()
})

const configChoices = {
  'model.aggregate.strategy': ['EASIEST', 'HARDEST', 'MEDIAN'],
  'data.dedup.enabled': ['true', 'false']
}
const fraction = { min: 0, max: 1, step: 0.05 }
const configLimits = {
  'probability.weight.rank': fraction,
  'probability.weight.line': fraction,
  'probability.threshold.wen': fraction,
  'probability.threshold.bao': fraction,
  'recommend.limit.per.layer': { min: 1, max: 30, precision: 0 },
  'recommend.cache.ttl.seconds': { min: 60, max: 3600, precision: 0 }
}

const configs = ref([])
const savingConfig = ref(false)

const importStatus = ref({})
const refreshing = ref(false)
const auditQuery = reactive({ province: '广东', examYear: 2026 })
const datasets = { plan: '分专业计划', school_score: '院校投档', major_score: '专业录取', ranking: '一分一段' }
const auditRows = ref([])
const auditLoading = ref(false)
let auditSeq = 0
async function loadCoverage() {
  const seq = ++auditSeq
  if (activeTab.value !== 'import' || !auditQuery.examYear) {
    auditLoading.value = false
    return
  }
  auditLoading.value = true
  try {
    const records = await getBatchCoverage({ ...auditQuery })
    if (seq !== auditSeq) return
    const groups = new Map()
    for (const row of records) {
      const key = JSON.stringify([row.category, row.batch])
      if (!groups.has(key)) groups.set(key, { category: row.category, batch: row.batch })
      groups.get(key)[row.dataset] = row
    }
    auditRows.value = [...groups.values()]
  } catch {
    if (seq === auditSeq) auditRows.value = []
  } finally {
    if (seq === auditSeq) auditLoading.value = false
  }
}
watch([activeTab, auditQuery], loadCoverage)

function formatNum(v) {
  if (v === null || v === undefined) return '—'
  return Number(v).toLocaleString('zh-CN')
}

function roleLabel(role) {
  return { STUDENT: '考生', PARENT: '家长', ADMIN: '管理员' }[role] || role
}

async function loadStats() {
  stats.value = await getDataStats()
}

let trendSeq = 0
function coverageLabel(status) {
  return ({ PARTIAL: '部分覆盖', COMPLETE: '完整覆盖', MISSING: '缺失' })[status] || '覆盖范围待核实'
}

async function loadTrend(reloadOptions = false) {
  const seq = ++trendSeq
  trendLoading.value = true
  trend.value = { years: [], topSchools: [] }
  chart?.clear()
  try {
    if (reloadOptions === true) {
      categoryOptions.value = []
      const data = await getTrendOptions({ province: trendQuery.province })
      if (seq !== trendSeq) return
      if (data.provinces?.length) trendProvinces.value = data.provinces.map(p => p.value)
      categoryOptions.value = (data.categories || []).map(c => c.value)
      if (!categoryOptions.value.includes(trendQuery.category)) {
        trendQuery.category = categoryOptions.value[0] || ''
      }
    }
    if (!trendQuery.category) return
    const result = await getTrend({ ...trendQuery })
    if (seq !== trendSeq) return
    trend.value = result
    await nextTick()
    if (seq === trendSeq) renderChart()
  } finally {
    if (seq === trendSeq) trendLoading.value = false
  }
}

function renderChart() {
  if (!chartRef.value) return
  if (!chart) {
    chart = init(chartRef.value)
  }
  const years = (trend.value.years || []).map((y) => y.examYear + '年')
  const planTotals = (trend.value.years || []).map((y) => y.planTotal == null ? null : Number(y.planTotal))
  const avgScores = (trend.value.years || []).map((y) => (y.avgScore == null ? null : Number(y.avgScore)))
  const controlLines = (trend.value.years || []).map((y) => (y.controlLine == null ? null : Number(y.controlLine)))
  chart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['招生计划数', '专业最低分均值', '本科批次控制线'] },
    grid: { left: 60, right: 80, top: 50, bottom: 40 },
    xAxis: { type: 'category', data: years },
    yAxis: [
      { type: 'value', name: '分数', min: 0, max: maxScoreFor(trendQuery.province) },
      { type: 'value', name: '招生计划数', splitLine: { show: false } }
    ],
    series: [
      {
        name: '招生计划数', type: 'bar', yAxisIndex: 1, data: planTotals,
        itemStyle: { color: '#409eff', opacity: 0.65 }, barMaxWidth: 46
      },
      {
        name: '专业最低分均值', type: 'line', yAxisIndex: 0, connectNulls: false, data: avgScores,
        itemStyle: { color: '#e6a23c' }, symbolSize: 8
      },
      {
        name: '本科批次控制线', type: 'line', yAxisIndex: 0, connectNulls: false, data: controlLines,
        itemStyle: { color: '#f56c6c' }, symbolSize: 8, lineStyle: { type: 'dashed' }
      }
    ]
  })
  chart.resize()
}

async function loadUsers() {
  userLoading.value = true
  try {
    const data = await listUsers(userQuery)
    users.value = data.records || []
    userTotal.value = data.total || 0
  } finally {
    userLoading.value = false
  }
}

async function loadUserStats() {
  userStats.value = await getUserStats()
}

function onResetUserQuery() {
  userQuery.keyword = ''
  userQuery.role = ''
  userQuery.page = 1
  loadUsers()
}

function onUserSizeChange() {
  userQuery.page = 1
  loadUsers()
}

async function onToggleUser(row, enabled) {
  try {
    await updateUserStatus(row.id, enabled ? 1 : 0)
    ElMessage.success(enabled ? '已启用' : '已禁用')
    await loadUsers()
    await loadUserStats()
  } catch (e) {
    await loadUsers()
  }
}

async function onResetPassword(row) {
  try {
    await ElMessageBox.confirm(`确定重置用户「${row.username}」的密码吗？重置后会结束现有会话并生成限时临时密码。`, '重置密码', { type: 'warning' })
  } catch (e) {
    return
  }
  const data = await resetUserPassword(row.id)
  await ElMessageBox.alert(`用户 ${data.username} 的临时密码为 ${data.temporaryPassword}，有效期至 ${formatDateTime(data.expiresAt)}。请私下交给本人，登录后须先修改密码。`, '密码已重置', {
    type: 'success'
  }).catch(() => {})
  ElMessage.success('密码已重置')
}

async function loadConfigs() {
  configs.value = await getConfigs()
}

function configError() {
  const values = Object.fromEntries(configs.value.map(row => [row.configKey, row.configValue]))
  for (const [key, raw] of Object.entries(values)) {
    const limits = configLimits[key]
    if (limits && (raw == null || raw === '' || !Number.isFinite(Number(raw)) || raw < limits.min || raw > limits.max
      || (limits.precision === 0 && !Number.isInteger(Number(raw))))) {
      return `${key} 应在 ${limits.min} 到 ${limits.max} 之间`
    }
    if (configChoices[key] && !configChoices[key].includes(raw)) return `请重新选择 ${key}`
  }
  if (Number(values['probability.weight.rank']) + Number(values['probability.weight.line']) <= 0) {
    return '两项模型权重不能同时为零'
  }
  const wen = Number(values['probability.threshold.wen'])
  if (wen <= 0 || wen >= Number(values['probability.threshold.bao'])) {
    return '稳妥阈值必须大于 0 且小于保底阈值'
  }
}

async function onSaveConfigs() {
  if (savingConfig.value || !configs.value.length) return
  const warning = configError()
  if (warning) return ElMessage.warning(warning)
  savingConfig.value = true
  try {
    configs.value = await updateConfigs(configs.value.map((c) => ({ configKey: c.configKey, configValue: c.configValue, version: c.version })))
    ElMessage.success('配置已保存')
  } finally {
    savingConfig.value = false
  }
}

async function loadImportStatus() {
  importStatus.value = await getImportStatus()
  if (activeTab.value === 'import') await loadCoverage()
}

async function onRefreshMajorStats() {
  refreshing.value = true
  try {
    const data = await refreshMajorStats()
    ElMessage.success(`聚合表已重建：${data.rows} 个专业，耗时 ${data.elapsedMs} ms`)
    await Promise.all([loadImportStatus(), loadStats()])
  } finally {
    refreshing.value = false
  }
}

function onResize() {
  if (chart) chart.resize()
}

onMounted(async () => {
  // 各模块并行加载，避免串行等待拖慢后台首屏
  window.addEventListener('resize', onResize)
  await Promise.allSettled([
    loadStats(),
    loadUserStats(),
    loadUsers(),
    loadConfigs(),
    loadImportStatus(),
    loadTrend(true)
  ])
})

onBeforeUnmount(() => {
  ++trendSeq
  window.removeEventListener('resize', onResize)
  if (chart) {
    chart.dispose()
    chart = null
  }
})
</script>

<style scoped>
.scope-label {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.stat-row {
  margin-bottom: 16px;
}
.stat-num {
  font-size: 22px;
  font-weight: 700;
  color: #409eff;
}
.stat-label {
  color: #909399;
  font-size: 12px;
  margin-top: 4px;
}
.chart-card {
  margin-bottom: 16px;
}
.mapping-note {
  margin-bottom: 12px;
}
.chart {
  width: 100%;
  height: 360px;
}
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.user-stats {
  color: #909399;
  font-size: 12px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
.import-actions {
  margin: 16px 0;
  display: flex;
  gap: 8px;
}
.note {
  color: #909399;
  font-size: 12px;
}
</style>
