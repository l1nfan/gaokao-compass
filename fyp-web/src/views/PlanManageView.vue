<template>
  <div>
    <el-tabs v-model="activeTab">
      <el-tab-pane label="方案评估" name="assessment">
        <el-alert v-if="!auth.isLoggedIn" type="info" :closable="false" show-icon class="guest-tip"
                  title="游客浏览：登录后可查看、评估、分享和导出自己的志愿方案。" />
        <el-card>
          <div class="toolbar no-print">
            <el-select v-model="selectedPlanId" :disabled="busy" placeholder="选择要评估的方案" style="width: 300px"
                       @change="loadAssessment">
              <el-option v-for="p in plans" :key="p.id"
                         :label="`${p.name}（${p.status === 'CONFIRMED' ? '已确认' : '草稿'}）`" :value="p.id" />
            </el-select>
            <el-button @click="loadAssessment">刷新</el-button>
            <el-button v-if="auth.isLoggedIn" type="primary" :disabled="toolbarDisabled || !assessment"
                       @click="optimizationPlanId = selectedPlanId">一键优化</el-button>
            <el-button :disabled="readOnly" @click="onRename">重命名</el-button>
            <el-button :disabled="toolbarDisabled" @click="onDuplicate">复制方案</el-button>
            <el-button type="warning" plain :disabled="toolbarDisabled" @click="openShare">分享方案</el-button>
            <el-button type="primary" plain :disabled="toolbarDisabled" @click="onExportCsv">导出 Excel（CSV）</el-button>
            <el-button type="success" plain :disabled="toolbarDisabled" @click="onExportPdf">导出 PDF</el-button>
            <el-button :disabled="toolbarDisabled" @click="onRecompute">重新评估</el-button>
            <el-button v-if="aiEnabled" type="primary" plain :disabled="toolbarDisabled || !assessment"
                       :loading="aiAuditing" @click="onAiAudit">AI 体检</el-button>
          </div>

          <el-alert type="info" :closable="false" show-icon class="model-note"
                    title="模型根据历史录取门槛估算概率。覆盖率表示已评估的志愿占比，缺少数据的志愿不计入均值。已确认方案可刷新评估，但不能修改志愿内容。" />

          <template v-if="assessment">
            <PlanSummary :plan="assessment" />

            <div v-if="aiEnabled" class="ai-audit-card">
              <div class="ai-audit-head">
                <div>
                  <span class="ai-badge">✨ AI</span>
                  <b>方案体检</b>
                  <span class="sub">体检时会向 DeepSeek 发送成绩、志愿和评估摘要，不会修改方案</span>
                </div>
                <el-button size="small" type="primary" plain :loading="aiAuditing" @click="onAiAudit">
                  {{ aiAudit ? '重新体检' : '开始体检' }}
                </el-button>
              </div>
              <el-alert v-if="aiAuditError" type="warning" :closable="false" show-icon :title="aiAuditError" />
              <div v-if="aiAudit" class="ai-audit-body">
                <p class="ai-audit-summary">{{ aiAudit.summary }}</p>
                <div v-for="(finding, i) in aiAudit.findings" :key="i" class="ai-finding">
                  <el-tag size="small" :type="aiLevelType(finding.level)">{{ finding.level }}</el-tag>
                  <b>{{ finding.title }}</b>
                  <div v-if="finding.evidence" class="ai-finding-line">依据：{{ finding.evidence }}</div>
                  <div v-if="finding.advice" class="ai-finding-line">建议：{{ finding.advice }}</div>
                </div>
                <div v-if="aiAudit.nextSteps?.length" class="ai-next-steps">
                  <div class="ai-section-title">下一步</div>
                  <div v-for="(step, i) in aiAudit.nextSteps" :key="i">· {{ step }}</div>
                </div>
                <div class="ai-disclaimer">{{ aiAudit.disclaimer }}</div>
              </div>
            </div>

            <PlanItems :items="assessment.items" />
          </template>
          <el-empty v-else description="请选择方案后查看评估结果" :image-size="70" />
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="方案对比" name="compare">
        <el-card>
          <div class="compare-select">
            <span class="label">选择 2~6 套方案进行对比：</span>
            <el-checkbox-group v-model="compareIds" :max="6" :disabled="comparing" @change="compare = null">
              <el-checkbox v-for="p in plans" :key="p.id" :value="p.id" class="plan-check">
                {{ p.name }}（{{ p.status === 'CONFIRMED' ? '已确认' : '草稿' }}）
              </el-checkbox>
            </el-checkbox-group>
            <el-button type="primary" :disabled="compareIds.length < 2" :loading="comparing" @click="onCompare">
              开始对比
            </el-button>
          </div>
          <el-alert v-if="compare?.note" :type="compare.versionMismatch ? 'warning' : 'info'" :title="compare.note" :closable="false" show-icon />
          <el-table v-if="compare" :data="compare.plans" border stripe class="compare-table">
            <el-table-column label="方案名称" min-width="190">
              <template #default="{ row }">
                <div class="plan-name">{{ row.name }}</div>
                <div class="plan-scope">{{ row.province || '—' }} · {{ row.examYear ?? '—' }} · {{ row.category || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="80" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'CONFIRMED' ? 'success' : 'info'">
                  {{ row.status === 'CONFIRMED' ? '已确认' : '草稿' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="score" label="分数" width="70" align="center" />
            <el-table-column prop="rankNo" label="位次" width="90" align="center" />
            <el-table-column prop="itemCount" label="志愿数" width="75" align="center" />
            <el-table-column label="冲 / 稳 / 保" width="105" align="center">
              <template #default="{ row }">
                {{ row.gradient.chong }} / {{ row.gradient.wen }} / {{ row.gradient.bao }}
              </template>
            </el-table-column>
            <el-table-column label="平均概率" width="90" align="center">
              <template #default="{ row }">{{ averageText(row.probabilities) }}</template>
            </el-table-column>
            <el-table-column label="覆盖率" width="90" align="center">
              <template #default="{ row }">
                <el-tooltip :content="coverageText(row.probabilities)" placement="top">
                  <span>{{ coverageShort(row.probabilities) }}</span>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column label="风险等级" width="116" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="riskTagType(row.riskLevel)">{{ row.riskLevel || '待评估' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="顺序" width="110" align="center">
              <template #default="{ row }">
                <el-tooltip :content="row.orderOk == null ? '尚未评估' : orderText(row)" placement="top">
                  <el-tag size="small" :type="row.orderOk == null ? 'info' : row.orderOk ? 'success' : 'warning'">
                    {{ orderShort(row) }}
                  </el-tag>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column label="版本" width="90" align="center">
              <template #default="{ row }">
                <el-tooltip :content="versionText(row)" placement="top">
                  <el-tag size="small" :type="row.modelVersion ? 'success' : 'info'" effect="plain">
                    {{ row.modelVersion ? '已评估' : '未评估' }}
                  </el-tag>
                </el-tooltip>
              </template>
            </el-table-column>
          </el-table>
          <el-empty v-else description="勾选至少两套方案开始对比" :image-size="70" />
        </el-card>
      </el-tab-pane>
      <el-tab-pane v-if="isParent" label="孩子方案（只读）" name="children">
        <el-card>
          <el-alert type="info" :closable="false" show-icon
                    title="家长可只读查看已绑定考生的志愿方案（依据家长绑定关系自动可见，不可修改）。" />
          <div class="compare-select" style="margin-top: 12px" v-if="children.length">
            <span class="label">已绑定考生：</span>
            <el-select v-model="selectedChildId" style="width: 220px" @change="loadChildPlans">
              <el-option v-for="c in children" :key="c.studentUserId"
                         :label="`${c.username}（${c.relation || '家长'}）`" :value="c.studentUserId" />
            </el-select>
          </div>
          <el-empty v-if="children.length === 0" description="尚未绑定考生，请先到「绑定的考生」页面绑定" :image-size="70" />
          <el-table v-else :data="childPlans" border stripe class="compare-table">
            <el-table-column prop="name" label="方案名称" min-width="150" />
            <el-table-column prop="status" label="状态" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.status === 'CONFIRMED' ? 'success' : 'info'">
                  {{ row.status === 'CONFIRMED' ? '已确认' : '草稿' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="score" label="分数" width="80" />
            <el-table-column prop="rankNo" label="位次" width="100" />
            <el-table-column prop="itemCount" label="志愿数" width="80" />
            <el-table-column label="冲/稳/保" width="120">
              <template #default="{ row }">{{ row.chongCount }} / {{ row.wenCount }} / {{ row.baoCount }}</template>
            </el-table-column>
            <el-table-column prop="riskLevel" label="风险等级" width="110" />
            <el-table-column label="更新时间" width="180">
              <template #default="{ row }">{{ formatDateTime(row.updatedAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="250" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="viewChildPlan(row)">查看评估</el-button>
                <el-button link type="success" @click="exportChildPlanCsv(row)">导出 CSV</el-button>
                <el-button link type="warning" @click="exportChildPlanPdf(row)">导出 PDF</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>
    </el-tabs>

    <PlanOptimizationDialog v-if="optimizationPlanId" :plan-id="optimizationPlanId"
                            @close="optimizationPlanId = null" @applied="onOptimized" />

    <el-dialog v-model="childDialogVisible" title="孩子方案评估（只读）" width="82%">
      <template v-if="childAssessment">
        <PlanSummary :plan="childAssessment" />
        <PlanItems :items="childAssessment.items" />
      </template>
      <el-empty v-else description="加载中..." :image-size="60" />
      <template #footer>
        <el-button @click="childDialogVisible = false">关闭</el-button>
        <el-button type="primary" plain @click="exportChildFromDialog">导出 CSV</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="shareDialogVisible" :title="'只读分享 · ' + (shareInfo?.planName || '')" width="560px">
      <el-alert type="info" :closable="false" show-icon
                title="分享码只包含方案信息、志愿项与概率，不包含账号和联系方式；分享码有效期为 30 天，过期后需要重新生成。" />
      <div v-if="shareInfo?.shareCode && !shareInfo?.expired" class="share-box">
        <el-form label-width="90px">
          <el-form-item label="分享码">
            <el-input :model-value="shareInfo.shareCode" readonly style="width: 220px" />
            <el-button type="primary" plain @click="copyText(shareInfo.shareCode)">复制分享码</el-button>
          </el-form-item>
          <el-form-item label="分享链接">
            <el-input :model-value="shareLink" readonly />
          </el-form-item>
          <el-form-item label="生成时间">
            <span>{{ formatDateTime(shareInfo.sharedAt) }}</span>
          </el-form-item>
          <el-form-item label="有效期至">
            <span>{{ formatDateTime(shareInfo.expiresAt) }}</span>
          </el-form-item>
        </el-form>
        <div class="share-actions">
          <el-button type="primary" @click="copyText(shareLink)">复制分享链接</el-button>
          <el-button @click="openSharedPage">打开分享页</el-button>
          <el-button type="danger" plain @click="onRevokeShare">取消分享</el-button>
        </div>
      </div>
      <el-empty v-else :description="shareInfo?.expired ? '分享已过期，请重新生成分享码' : '尚未分享该方案'" :image-size="70">
        <el-button type="primary" @click="onGenerateShare">{{ shareInfo?.expired ? '重新生成分享码' : '生成分享码' }}</el-button>
      </el-empty>
      <template #footer>
        <el-button @click="shareDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { riskTagType, averageText, coverageText, orderText } from '../utils/plan'
import PlanSummary from '../components/PlanSummary.vue'
import PlanItems from '../components/PlanItems.vue'
import PlanOptimizationDialog from '../components/PlanOptimizationDialog.vue'
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import { useLoginGate } from '../composables/useLoginGate'
import {
  comparePlans, createPlanShare, duplicatePlan, exportPlanCsv, exportPlanPdf as exportPlanPdfApi,
  exportStudentPlanCsv, exportStudentPlanPdf, getPlanAssessment,
  getPlanShare, getStudentPlanAssessment, listChildren, listPlans, listStudentPlans, recomputePlan,
  revokePlanShare, updatePlan, auditPlan, getAiStatus
} from '../api/recommend'
import { formatDateTime } from '../utils/format'

const auth = useAuthStore()
const { ensureLogin } = useLoginGate()
const isParent = computed(() => auth.role === 'PARENT')

const activeTab = ref('assessment')
const plans = ref([])
const selectedPlanId = ref(null)
const assessment = ref(null)
const optimizationPlanId = ref(null)
const busy = ref(false)
const toolbarDisabled = computed(() => busy.value || (auth.isLoggedIn && !selectedPlanId.value))
const readOnly = computed(() => toolbarDisabled.value || assessment.value?.status === 'CONFIRMED'
  || plans.value.find(p => p.id === selectedPlanId.value)?.status === 'CONFIRMED')
const aiEnabled = ref(false)
const aiAuditing = ref(false)
const aiAudit = ref(null)
const aiAuditError = ref('')
let assessmentSeq = 0
const compareIds = ref([])
const compare = ref(null)
const comparing = ref(false)

// 家长只读查看孩子方案
const children = ref([])
const selectedChildId = ref(null)
const childPlans = ref([])
const childDialogVisible = ref(false)
const childAssessment = ref(null)

const shareDialogVisible = ref(false)
const shareInfo = ref(null)
const shareLink = computed(() => {
  const code = shareInfo.value?.shareCode
  return code && !shareInfo.value?.expired ? `${window.location.origin}/share/${code}` : ''
})

const aiLevelType = (level) => (level === '高' ? 'danger' : level === '中' ? 'warning' : 'success')

async function loadAiStatus() {
  try {
    const data = await getAiStatus()
    aiEnabled.value = data?.enabled === true
  } catch (e) {
    aiEnabled.value = false
  }
}

async function onAiAudit() {
  if (!(await ensureLogin('登录后才能使用 AI 方案体检'))) {
    return
  }
  const id = selectedPlanId.value
  const seq = assessmentSeq
  if (!id || !assessment.value || aiAuditing.value) return
  const isCurrent = () => seq === assessmentSeq && id === selectedPlanId.value
  aiAuditing.value = true
  aiAuditError.value = ''
  try {
    const audit = await auditPlan(id)
    if (isCurrent()) aiAudit.value = audit
  } catch (e) {
    if (isCurrent()) aiAuditError.value = e?.message || 'AI 方案体检失败，请稍后重试'
  } finally {
    if (isCurrent()) aiAuditing.value = false
  }
}

async function loadPlans() {
  if (!auth.isLoggedIn) {
    plans.value = []
    return
  }
  plans.value = await listPlans()
  if (!selectedPlanId.value && plans.value.length) {
    selectedPlanId.value = plans.value[0].id
  }
}

async function loadAssessment() {
  if (!auth.isLoggedIn) {
    await ensureLogin('登录后才能查看方案评估')
    return
  }
  const seq = ++assessmentSeq
  const id = selectedPlanId.value
  assessment.value = null
  aiAuditing.value = false
  aiAudit.value = null
  aiAuditError.value = ''
  if (!id) return
  const data = await getPlanAssessment(id)
  if (seq === assessmentSeq && id === selectedPlanId.value) assessment.value = data
}

async function onRecompute() {
  if (!(await ensureLogin('登录后才能重新评估方案'))) {
    return
  }
  busy.value = true
  try {
    await recomputePlan(selectedPlanId.value)
    await loadAssessment()
    compare.value = null
  } finally {
    busy.value = false
  }
  ElMessage.success('已重新评估（仅更新概率，不改变志愿内容）')
}

async function onRename() {
  if (!(await ensureLogin('登录后才能重命名方案'))) {
    return
  }
  const current = assessment.value?.name || plans.value.find((p) => p.id === selectedPlanId.value)?.name || ''
  try {
    const { value } = await ElMessageBox.prompt('请输入新的方案名称', '重命名方案', {
      inputValue: current,
      inputPattern: /\S+/,
      inputErrorMessage: '方案名称不能为空'
    })
    if (readOnly.value) return
    busy.value = true
    await updatePlan(selectedPlanId.value, { name: value.trim() })
    await loadPlans()
    await loadAssessment()
    ElMessage.success('方案已重命名')
  } catch (e) {
    // 用户取消，接口错误由拦截器提示。
  } finally {
    busy.value = false
  }
}

async function onOptimized(draft) {
  optimizationPlanId.value = null
  plans.value = [draft, ...plans.value]
  selectedPlanId.value = draft.id
  ElMessage.success('已生成优化草稿，原方案已保留')
  await loadAssessment()
}

async function onDuplicate() {
  if (!(await ensureLogin('登录后才能复制方案'))) {
    return
  }
  busy.value = true
  try {
    const data = await duplicatePlan(selectedPlanId.value)
    await loadPlans()
    selectedPlanId.value = data.id
    await loadAssessment()
  } finally {
    busy.value = false
  }
  ElMessage.success('已复制方案（包含全部志愿项）')
}

async function openShare() {
  if (!(await ensureLogin('登录后才能分享方案'))) {
    return
  }
  const id = selectedPlanId.value
  const info = await getPlanShare(id)
  if (id !== selectedPlanId.value || info.planId !== id) return
  shareInfo.value = info
  shareDialogVisible.value = true
}

async function onGenerateShare() {
  const current = shareInfo.value
  const info = await createPlanShare(current.planId)
  if (current !== shareInfo.value) return
  shareInfo.value = info
  ElMessage.success('分享码已生成')
}

async function onRevokeShare() {
  try {
    await ElMessageBox.confirm('取消分享后旧分享码立即失效，确定取消吗？', '取消分享', { type: 'warning' })
  } catch (e) {
    return
  }
  const current = shareInfo.value
  await revokePlanShare(current.planId)
  const info = await getPlanShare(current.planId)
  if (current !== shareInfo.value) return
  shareInfo.value = info
  ElMessage.success('已取消分享')
}

function openSharedPage() {
  if (shareLink.value) {
    window.open(shareLink.value, '_blank')
  }
}

async function copyText(text) {
  if (!text) {
    return
  }
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制')
  } catch (e) {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}

async function onExportCsv() {
  if (!(await ensureLogin('登录后才能导出方案'))) {
    return
  }
  const id = selectedPlanId.value
  const name = assessment.value?.name || id
  downloadBlob(await exportPlanCsv(id), `志愿方案-${name}.csv`)
  ElMessage.success('已导出 CSV，可用 Excel 打开')
}

async function onExportPdf() {
  if (!(await ensureLogin('登录后才能导出方案 PDF'))) {
    return
  }
  if (!selectedPlanId.value) {
    return
  }
  const id = selectedPlanId.value
  const name = assessment.value?.name || id
  downloadBlob(await exportPlanPdfApi(id), `志愿方案-${name}.pdf`, 'application/pdf')
  ElMessage.success('PDF 已导出')
}

function orderShort(row) {
  if (row.orderOk == null) return '—'
  return row.orderOk ? '符合梯度' : '待调整'
}

function coverageShort(probabilities) {
  return probabilities?.coveragePercent != null ? probabilities.coveragePercent + '%' : '—'
}

function versionText(row) {
  return '模型 ' + (row.modelVersion || '—') + ' · 数据 ' + (row.dataVersion || '—')
}

async function onCompare() {
  if (!(await ensureLogin('登录后才能对比方案'))) {
    return
  }
  comparing.value = true
  try {
    compare.value = await comparePlans(compareIds.value)
  } finally {
    comparing.value = false
  }
}

/* ===== 家长只读查看孩子方案 ===== */
async function loadChildren() {
  if (!isParent.value) return
  children.value = await listChildren()
  if (children.value.length) {
    selectedChildId.value = children.value[0].studentUserId
    await loadChildPlans()
  }
}

let childSeq = 0
async function loadChildPlans() {
  const seq = ++childSeq
  childPlans.value = []
  childAssessment.value = null
  childDialogVisible.value = false
  if (!selectedChildId.value) return
  const data = await listStudentPlans(selectedChildId.value)
  if (seq === childSeq) childPlans.value = data
}

async function viewChildPlan(row) {
  const seq = ++childSeq
  const data = await getStudentPlanAssessment(selectedChildId.value, row.id)
  if (seq !== childSeq) return
  childAssessment.value = data
  childDialogVisible.value = true
}

function downloadBlob(blob, filename, mime = 'text/csv;charset=utf-8') {
  const file = new Blob([blob], { type: mime })
  const url = URL.createObjectURL(file)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}

async function exportChildPlanCsv(row) {
  const blob = await exportStudentPlanCsv(selectedChildId.value, row.id)
  downloadBlob(blob, `孩子志愿方案-${row.name || row.id}.csv`)
  ElMessage.success('已导出 CSV，可用 Excel 打开')
}

async function exportChildPlanPdf(row) {
  const blob = await exportStudentPlanPdf(selectedChildId.value, row.id)
  downloadBlob(blob, `孩子志愿方案-${row.name || row.id}.pdf`, 'application/pdf')
  ElMessage.success('已导出 PDF')
}

async function exportChildFromDialog() {
  if (!childAssessment.value) return
  const blob = await exportStudentPlanCsv(selectedChildId.value, childAssessment.value.planId)
  downloadBlob(blob, `孩子志愿方案-${childAssessment.value.name || childAssessment.value.planId}.csv`)
  ElMessage.success('已导出 CSV，可用 Excel 打开')
}

onMounted(async () => {
  await loadAiStatus()
  if (!auth.isLoggedIn) {
    return
  }
  await loadPlans()
  if (isParent.value) {
    activeTab.value = 'children'
    await loadChildren()
  }
  await loadAssessment()
})
</script>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.guest-tip {
  margin-bottom: 12px;
}
.item-table {
  margin-top: 8px;
}
.compare-select {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.compare-select .label {
  color: #606266;
  font-size: 13px;
}
.plan-check {
  margin-right: 10px;
}
.compare-table {
  margin-top: 8px;
}
.compare-table :deep(.el-table__cell) {
  padding: 8px 0;
}
.plan-name {
  font-weight: 600;
  line-height: 1.35;
}
.plan-scope {
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.35;
}
.share-box {
  margin-top: 16px;
}
.share-actions {
  display: flex;
  gap: 10px;
  justify-content: flex-end;
}
.model-note {
  margin: 10px 0 14px;
}
.ai-audit-card {
  border: 1px solid #e1eaf7;
  border-radius: 8px;
  padding: 12px 14px;
  margin: 12px 0;
  background: #fafcff;
}
.ai-audit-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  color: #303133;
}
.ai-badge {
  display: inline-block;
  color: #409eff;
  background: #ecf5ff;
  border-radius: 4px;
  padding: 1px 5px;
  margin-right: 4px;
  font-size: 12px;
}
.ai-audit-body {
  margin-top: 10px;
  color: #606266;
  font-size: 13px;
  line-height: 1.8;
}
.ai-audit-summary {
  color: #303133;
  font-size: 14px;
  margin: 4px 0 8px;
}
.ai-finding {
  padding: 8px 0;
  border-top: 1px dashed #e1eaf7;
}
.ai-finding b {
  margin-left: 6px;
}
.ai-finding-line {
  margin-top: 3px;
}
.ai-next-steps {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed #e1eaf7;
}
.ai-section-title {
  font-weight: 600;
  color: #303133;
  margin-bottom: 3px;
}
.ai-disclaimer {
  margin-top: 8px;
  color: #a8abb2;
  font-size: 12px;
}
</style>
