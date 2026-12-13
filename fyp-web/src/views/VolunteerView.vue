<template>
  <div>
    <el-alert v-if="!auth.isLoggedIn" type="info" :closable="false" show-icon class="guest-tip">
      <template #title>
        游客浏览：可以查看志愿填报页面，创建/保存方案、添加志愿、确认提交需要登录或注册。
      </template>
    </el-alert>
    <el-alert v-if="isParent" type="info" :closable="false" show-icon class="parent-tip">
      <template #title>
        家长账号：可新建并保存自己的方案草稿；如需查看孩子的志愿方案，请到
        <router-link to="/plans" class="parent-link">方案评估 → 孩子方案</router-link>
        （只读）。
      </template>
    </el-alert>
    <el-row v-loading="saving || savingItem || loadingDetail" :gutter="16">
      <el-col :xs="24" :sm="9">
        <el-card class="plan-card">
          <template #header>
            <div class="card-header">
              <span>我的志愿方案</span>
              <el-button size="small" type="primary" :disabled="saving || savingItem || loadingDetail" @click="onNewPlan">新建方案</el-button>
            </div>
          </template>
          <el-empty v-if="plans.length === 0" description="还没有方案，填写右侧信息后点保存即可创建" :image-size="60" />
          <div v-else class="plan-list">
            <div v-for="p in plans" :key="p.id" class="plan-item"
                 :class="{ active: p.id === currentPlanId }" @click="selectPlan(p.id)">
              <div class="plan-title">
                <span>{{ p.name }}</span>
                <el-tag size="small" :type="p.status === 'CONFIRMED' ? 'success' : 'info'">
                  {{ p.status === 'CONFIRMED' ? '已确认' : '草稿' }}
                </el-tag>
              </div>
              <div class="plan-meta">{{ p.province }} · {{ p.examYear }} · {{ p.category }} · {{ p.score ?? '—' }} 分</div>
              <div class="plan-meta">
                志愿 {{ p.itemCount }} 个 · 冲 {{ p.chongCount }} / 稳 {{ p.wenCount }} / 保 {{ p.baoCount }}
                <span class="risk">{{ p.riskLevel }}</span>
              </div>
            </div>
          </div>
        </el-card>

        <el-card class="form-card">
          <template #header>
            <span>{{ currentPlanId ? (isConfirmed ? '方案信息（已确认，只读）' : '编辑方案信息') : '新建方案' }}</span>
          </template>
          <el-form :model="planForm" label-width="76px" size="small" :disabled="saving || loadingDetail" class="plan-form">
            <el-form-item label="方案名称">
              <el-input v-model="planForm.name" placeholder="如：冲稳保均衡版" :disabled="isConfirmed" />
            </el-form-item>
            <el-form-item v-if="isParent" label="绑定考生">
              <el-select v-model="planForm.studentUserId" :disabled="isConfirmed || !!detail.studentUserId"
                         placeholder="请选择考生" @change="selectStudent">
                <el-option v-for="s in students" :key="s.studentUserId" :label="s.username" :value="s.studentUserId" />
              </el-select>
            </el-form-item>
            <el-row :gutter="10">
              <el-col :span="12">
                <el-form-item label="高考省份">
                  <el-select v-model="planForm.province" :disabled="isConfirmed" @change="onPlanScopeChange">
                    <el-option v-for="p in provinces" :key="p" :label="p" :value="p" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="高考年份">
                  <el-input-number v-model="planForm.examYear" :min="2022" :max="2035" :disabled="isConfirmed"
                                   controls-position="right" @change="onPlanScopeChange" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="科类">
                  <el-select v-model="planForm.category" :disabled="isConfirmed" @change="onPlanScopeChange">
                    <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="分数">
                  <el-input-number v-model="planForm.score" :min="0" :max="maxScoreFor(planForm.province)"
                                   :disabled="isConfirmed" controls-position="right" @change="onPlanScoreChange" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="位次">
                  <el-input-number v-model="planForm.rankNo" :min="1" :disabled="isConfirmed"
                                   controls-position="right" @change="onPlanRankChange" />
                </el-form-item>
              </el-col>
              <el-col :span="24">
                <el-form-item label="考生选科">
                  <SubjectChoice v-model="planForm.subjectChoice" :disabled="isConfirmed" />
                </el-form-item>
              </el-col>
            </el-row>
            <el-form-item label="备注">
              <el-input v-model="planForm.remark" :disabled="isConfirmed" />
            </el-form-item>
          </el-form>
          <el-alert v-if="notes" type="info" :closable="false" :title="notes" />
          <div class="form-actions">
            <el-button type="primary" :loading="saving" :disabled="isConfirmed" @click="savePlan">
              {{ currentPlanId ? '保存修改' : '创建方案' }}
            </el-button>
            <el-button v-if="isStudent && !isConfirmed" type="success" :disabled="!canSubmit" @click="submitCurrentPlan">模拟确认提交</el-button>
            <el-button v-if="isConfirmed" type="primary" @click="copyPlan">复制为新草稿</el-button>
            <el-button v-if="currentPlanId && !isConfirmed" type="danger" plain @click="removePlan">删除方案</el-button>
          </div>
          <el-alert v-if="isConfirmed" type="success" :closable="false" show-icon
                    title="已在本系统模拟确认。内容只读，复制为草稿后可以重新评估。" />
          <el-alert v-else-if="auth.isLoggedIn && !isStudent" type="info" :closable="false" show-icon
                    title="家长可保存方案草稿，模拟确认需由考生本人完成。" />
        </el-card>
      </el-col>

      <el-col :xs="24" :sm="15">
        <el-card class="volunteer-card">
          <template #header>
            <div class="card-header">
              <span>志愿表（可拖拽排序）</span>
              <div>
                <el-button size="small" type="primary" :disabled="!planEditable && auth.isLoggedIn" @click="openItemDialog()">添加志愿</el-button>
                <el-button size="small" :disabled="!planEditable || saving" @click="recompute">重新评估</el-button>
              </div>
            </div>
          </template>

          <template v-if="currentPlanId">
            <div class="gradient-bar">
              <el-tag type="danger" effect="plain">冲 {{ gradient.chong }}</el-tag>
              <el-tag type="warning" effect="plain">稳 {{ gradient.wen }}</el-tag>
              <el-tag type="success" effect="plain">保 {{ gradient.bao }}</el-tag>
              <el-tag type="info" effect="plain">待评估 {{ gradient.unknown }}</el-tag>
              <span class="risk-label">风险等级：<b>{{ gradient.riskLevel }}</b></span>
            </div>

            <ul v-if="items.length" class="volunteer-list">
              <li v-for="(item, index) in items" :key="item.id"
                  class="volunteer-item" :class="{ dragging: dragIndex === index, expanded: detailId === item.id }"
                  :draggable="planEditable" @dragstart="onDragStart(index)" @dragover.prevent @drop="onDrop(index)">
                <div class="vol-row" @click="toggleDetail(item.id)">
                  <span class="drag-handle" title="按住拖拽排序" @click.stop>⋮⋮</span>
                  <span class="order" :class="bucketClass(item.bucket)">{{ index + 1 }}</span>
                  <div class="vol-info">
                    <div class="vol-school">{{ item.schoolName }}</div>
                    <div class="vol-major">
                      {{ item.majorName || '（未指定专业）' }}
                      <span class="muted"> · {{ item.batch || '—' }}<template v-if="item.majorGroup"> · {{ item.majorGroup }} 组</template></span>
                    </div>
                    <div class="vol-meta">
                      <el-tag size="small" :type="eligibilityTag(item).type" effect="plain">{{ eligibilityTag(item).text }}</el-tag>
                      <span class="muted">历史 {{ historyYears(item.historyScope) }}</span>
                      <span v-if="item.subjectRequirement" class="muted">{{ item.subjectRequirement }}</span>
                    </div>
                  </div>
                  <div class="vol-eval">
                    <el-tag v-if="item.bucket" :type="bucketType(item.bucket)" size="small">{{ item.bucket }}</el-tag>
                    <span v-if="item.probability !== null && item.probability !== undefined" class="prob">
                      {{ (Number(item.probability) * 100).toFixed(1) }}%
                    </span>
                    <span v-else class="prob muted">待评估</span>
                    <span class="predicted">门槛 {{ item.predictedRank ? formatRank(item.predictedRank) : '—' }}</span>
                  </div>
                  <div v-if="planEditable" class="ops" @click.stop>
                    <el-button link size="small" :disabled="index === 0" @click="move(index, -1)">上移</el-button>
                    <el-button link size="small" :disabled="index === items.length - 1" @click="move(index, 1)">下移</el-button>
                    <el-button link size="small" type="primary" @click="openItemDialog(item)">编辑</el-button>
                    <el-button link size="small" type="danger" @click="removeItem(item)">删除</el-button>
                  </div>
                  <span class="chevron" :class="{ open: detailId === item.id }">›</span>
                </div>
                <div v-if="detailId === item.id" class="vol-detail">
                  <TargetNotes :item="item" />
                </div>
              </li>
            </ul>
            <el-empty v-else description="还没有志愿，点击右上角「添加志愿」" :image-size="60" />

            <div v-if="gradient.tips && gradient.tips.length" class="tips-box">
              <div class="tips-head">需要注意</div>
              <div v-for="(tip, i) in gradient.tips" :key="i" class="tips-line">· {{ tip }}</div>
            </div>
          </template>
          <el-empty v-else description="请先创建或选择一个方案" :image-size="60" />
        </el-card>
      </el-col>
    </el-row>

    <el-dialog v-model="dialogVisible" :close-on-click-modal="!savingItem" :close-on-press-escape="!savingItem" :show-close="!savingItem" :title="editingItemId ? '编辑志愿' : '添加志愿'" width="560px">
      <el-form :model="itemForm" :disabled="savingItem" label-width="88px">
        <el-form-item label="院校名称" required>
          <el-select v-model="itemForm.schoolName" @change="changeSchool" filterable remote allow-create default-first-option
                     :remote-method="searchSchools" :loading="schoolLoading"
                     placeholder="输入关键字搜索院校，也可直接输入" style="width: 100%">
            <el-option v-for="s in schoolOptions" :key="s" :label="s" :value="s" />
          </el-select>
        </el-form-item>
        <el-form-item label="专业名称">
          <el-select :model-value="itemForm.majorName" @change="chooseMajor" filterable remote allow-create
                     :remote-method="searchMajors" :loading="majorLoading"
                     placeholder="输入关键字搜索专业，也可直接输入" style="width: 100%">
            <el-option v-for="m in majorOptions" :key="m.key" :label="m.label" :value="m.key" />
          </el-select>
          <span v-if="planYear && planYear !== planForm.examYear" class="muted">
            专业联想参考 {{ planYear }} 年招生计划，方案年份仍为 {{ planForm.examYear }} 年
          </span>
        </el-form-item>
        <el-form-item label="院校代码">
          <el-input v-model="itemForm.schoolCode" />
        </el-form-item>
        <el-form-item label="专业代码">
          <el-input v-model="itemForm.majorCode" />
        </el-form-item>
        <el-form-item label="招生类型">
          <el-input v-model="itemForm.enrollType" placeholder="请按招生计划填写" />
        </el-form-item>
        <el-form-item label="专业说明">
          <el-input v-model="itemForm.majorNote" placeholder="方向、校区或专业限制" />
        </el-form-item>
        <el-form-item label="专业组">
          <el-input v-model="itemForm.majorGroup" placeholder="如：（201）" />
        </el-form-item>
        <el-form-item label="批次">
          <el-select v-model="itemForm.batch" filterable clearable allow-create default-first-option
                     placeholder="请选择或输入批次" style="width: 100%">
            <el-option v-for="b in batchOptions" :key="b" :label="b" :value="b" />
          </el-select>
        </el-form-item>
        <el-form-item label="选科要求">
          <el-select v-model="itemForm.subjectRequirement" filterable clearable allow-create default-first-option
                     placeholder="请选择或输入选科要求" style="width: 100%">
            <el-option v-for="s in subjectOptions" :key="s" :label="s" :value="s" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="itemForm.remark" />
        </el-form-item>
        <el-alert type="info" :closable="false" show-icon
                  title="选定院校后可按该校招生计划选择专业。手动输入或参考历史计划时，请自行核实专业组、方向与招生限制。" />
      </el-form>
      <template #footer>
        <el-button :disabled="savingItem" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingItem" @click="saveItem">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { provinces, useExamScope, defaultYear } from '../composables/useExamScope'
import { targetFields, bucketType, eligibilityTag } from '../utils/plan'
import TargetNotes from '../components/TargetNotes.vue'
import { listMyStudents } from '../api/auth'
import SubjectChoice from '../components/SubjectChoice.vue'
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useAuthStore } from '../stores/auth'
import {
  addPlanItem, createPlan, duplicatePlan, deletePlan, deletePlanItem, getPlan, listPlans,
  recomputePlan, sortPlanItems, submitPlan, updatePlan, updatePlanItem
} from '../api/recommend'
import { getMajorPlans, getMajorPage, getUniversityPage, getScoreFilters, getMajorFilters, getScoreToRank, getRankToScore } from '../api/data'
import { useLoginGate } from '../composables/useLoginGate'
import { maxScoreFor } from '../utils/score'

const auth = useAuthStore()
const { ensureLogin } = useLoginGate()
const students = ref([])

const plans = ref([])
const currentPlanId = ref(null)
const detail = ref({ items: [], gradient: {} })
const saving = ref(false)
const loadingDetail = ref(false)
const planForm = reactive({
  name: '', province: '广东', examYear: defaultYear, category: '物理类',
  score: null, rankNo: null, studentUserId: null, subjectChoice: '', remark: ''
})

const { categories, planYear, notes } = useExamScope(planForm)
const dialogVisible = ref(false)
const editingItemId = ref(null)
const savingItem = ref(false)
const itemForm = reactive({
  ...targetFields(), remark: ''
})
const schoolOptions = ref([])
const majorOptions = ref([])
const schoolLoading = ref(false)
const majorLoading = ref(false)
const batchOptions = ref([])
const subjectOptions = ref([])
const dragIndex = ref(-1)
const detailId = ref(null)
let conversionId = 0

const items = computed(() => detail.value.items || [])
const gradient = computed(() => detail.value.gradient || { total: 0, chong: 0, wen: 0, bao: 0, unknown: 0, riskLevel: '—', tips: [] })
const isStudent = computed(() => auth.role === 'STUDENT')
const isParent = computed(() => auth.role === 'PARENT')
const isConfirmed = computed(() => detail.value.status === 'CONFIRMED')
const planEditable = computed(() => !!currentPlanId.value && !isConfirmed.value)
const canSubmit = computed(() => isStudent.value && planEditable.value && items.value.length > 0 && !saving.value)

function bucketClass(bucket) {
  return bucket === '冲' ? 'order-chong' : bucket === '稳' ? 'order-wen' : bucket === '保' ? 'order-bao' : ''
}

function toggleDetail(id) {
  detailId.value = detailId.value === id ? null : id
}

function historyYears(scope) {
  const match = /^(\d+)\s*年/.exec(scope || '')
  return match ? match[1] + ' 年' : '—'
}

function formatRank(value) {
  return Number(value).toLocaleString('zh-CN')
}

async function loadPlans() {
  if (!auth.isLoggedIn) {
    plans.value = []
    return
  }
  plans.value = await listPlans()
  if (!currentPlanId.value && plans.value.length) {
    await selectPlan(plans.value[0].id)
  } else if (currentPlanId.value && plans.value.length && !plans.value.some((p) => p.id === currentPlanId.value)) {
    await selectPlan(plans.value[0].id)
  }
}

async function selectPlan(id) {
  if (saving.value || savingItem.value || loadingDetail.value) return
  loadingDetail.value = true
  try {
    applyPlan(await getPlan(id))
  } finally {
    loadingDetail.value = false
  }
}

function applyPlan(data) {
  conversionId++
  dragIndex.value = -1
  detailId.value = null
  currentPlanId.value = data.id
  detail.value = data
  Object.assign(planForm, {
    name: data.name || '',
    province: data.province || '广东',
    examYear: data.examYear || defaultYear,
    studentUserId: data.studentUserId ?? null,
    subjectChoice: data.subjectChoice || '',
    category: data.category || '物理类',
    score: data.score ?? null,
    rankNo: data.rankNo ?? null,
    remark: data.remark || ''
  })
}

function selectStudent(id) {
  const profile = students.value.find(student => student.studentUserId === id)?.profile || {}
  conversionId++
  Object.assign(planForm, {
    province: profile.province || '', examYear: profile.examYear || defaultYear,
    category: profile.category || '', subjectChoice: profile.subjectChoice || '',
    score: profile.score ?? null, rankNo: profile.rankNo ?? null
  })
}

async function copyPlan() {
  if (!currentPlanId.value || saving.value) return
  saving.value = true
  try {
    applyPlan(await duplicatePlan(currentPlanId.value))
    await loadPlans()
    ElMessage.success('已复制为新草稿')
  } finally {
    saving.value = false
  }
}

function onNewPlan() {
  conversionId++
  currentPlanId.value = null
  detail.value = { items: [], gradient: { total: 0, chong: 0, wen: 0, bao: 0, unknown: 0, riskLevel: '空方案', tips: [] } }
  Object.assign(planForm, {
    name: '', province: '广东', examYear: defaultYear, category: '物理类',
    score: null, rankNo: null, studentUserId: null, subjectChoice: '', remark: ''
  })
}

async function savePlan() {
  if (!(await ensureLogin('登录后才能保存志愿方案'))) {
    return
  }
  if (!validatePlan() || saving.value || isConfirmed.value) return
  saving.value = true
  try {
    if (currentPlanId.value) {
      applyPlan(await updatePlan(currentPlanId.value, planPayload()))
      ElMessage.success('方案已保存，志愿概率已按新的分数/位次重新评估')
    } else {
      applyPlan(await createPlan(planPayload()))
      ElMessage.success('方案已创建')
    }
    await loadPlans()
  } finally {
    saving.value = false
  }
}

/** 只在用户修改成绩时换算。保存已有精确位次的方案时，不能按分数再次覆盖位次。 */
async function syncPlanScoreRank(source) {
  const id = ++conversionId
  const { province, examYear, category, score, rankNo } = planForm
  if (!province || !examYear || !category) return
  const scope = { province, examYear, category }
  try {
    if (source === 'rank' && rankNo != null) {
      const data = await getRankToScore({ ...scope, rank: rankNo })
      if (id === conversionId && data?.scoreValue != null) {
        planForm.score = Number(data.scoreValue)
      }
    } else if (source === 'score' && score != null) {
      const data = await getScoreToRank({ ...scope, score })
      if (id === conversionId && data?.cumulativeCount != null) {
        planForm.rankNo = Number(data.cumulativeCount)
      }
    }
  } catch (e) {
    // 一分一段缺失时保留原输入，后端保存时会再次尝试校正
  }
}

function onPlanScoreChange() {
  if (planForm.score != null) planForm.rankNo = null
  return syncPlanScoreRank('score')
}

function onPlanRankChange() {
  if (planForm.rankNo != null) planForm.score = null
  return syncPlanScoreRank('rank')
}

function onPlanScopeChange() {
  planForm.rankNo = null
  if (!categories.value.includes(planForm.category)) planForm.category = ''
  planForm.subjectChoice = ''
  if (planForm.score > maxScoreFor(planForm.province)) planForm.score = null
  return syncPlanScoreRank('score')
}

function validatePlan() {
  if (isParent.value && !planForm.studentUserId) {
    ElMessage.warning('请先选择已绑定的考生')
    return false
  }
  if (!planForm.name?.trim()) {
    ElMessage.warning('请填写方案名称')
    return false
  }
  if (!planForm.examYear) {
    ElMessage.warning('请填写高考年份')
    return false
  }
  return true
}

function planPayload() {
  return { ...planForm, score: planForm.score ?? null, rankNo: planForm.rankNo ?? null }
}

/** 更新方案接口已同时重评全部志愿。保存失败时让调用中断，不提交旧草稿。 */
async function persistPlanContextIfChanged() {
  if (!planEditable.value) return false
  const data = planPayload()
  if (Object.keys(data).every(key => (data[key] ?? '') === (detail.value[key] ?? ''))) return false
  applyPlan(await updatePlan(currentPlanId.value, data))
  return true
}

function itemFilterYear() {
  return planYear.value ?? planForm.examYear
}

function filterItemSubjects(list) {
  const category = planForm.category || ''
  if (category.includes('物理')) {
    return list.filter((s) => s.startsWith('首选物理'))
  }
  if (category.includes('历史')) {
    return list.filter((s) => s.startsWith('首选历史'))
  }
  return list
}

let filterSeq = 0
async function loadItemFilterOptions() {
  const seq = ++filterSeq
  batchOptions.value = []
  subjectOptions.value = []
  try {
    const [scoreData, majorData] = await Promise.all([
      getScoreFilters({ province: planForm.province || undefined, examYear: itemFilterYear() || undefined }),
      getMajorFilters({ province: planForm.province || undefined, examYear: itemFilterYear() || undefined })
    ])
    if (seq !== filterSeq || !dialogVisible.value) return
    batchOptions.value = [...new Set([...(majorData.batches || []), ...(scoreData.batches || [])].map(o => o.value))]
    subjectOptions.value = filterItemSubjects(
      [...new Set((majorData.subjectRequirements || []).map((o) => o.value))]
    )
  } catch (e) {
    // 下拉加载失败时保留已输入值，用户仍可手动填写
  }
}

async function submitCurrentPlan() {
  if (!(await ensureLogin('登录后才能确认模拟方案'))) {
    return
  }
  if (!canSubmit.value || !validatePlan()) return
  try {
    const uncertain = items.value.filter(i => i.referenceOnly || i.eligibility !== 'MATCH' || i.probability == null)
    const warning = uncertain.length ? `当前有 ${uncertain.length} 项缺少计划、资格核验或概率，请核实。\n` : ''
    await ElMessageBox.confirm(warning + '仅在本系统保存并锁定模拟方案，不会提交到省考试院。确认后可复制为新草稿。是否继续？', '模拟确认', {
      type: 'warning', confirmButtonText: '确认提交', cancelButtonText: '再想想'
    })
  } catch (e) {
    return
  }
  saving.value = true
  try {
    await persistPlanContextIfChanged()
    if (!planForm.province || !planForm.category || (planForm.score == null && planForm.rankNo == null)) {
      return ElMessage.warning('模拟确认前请完整填写省份、年份、科类和成绩')
    }
    if (items.value.some(i => !i.schoolName || !i.majorName || !i.batch || i.eligibility === 'MISMATCH')) {
      return ElMessage.warning('请补齐每个志愿的院校、专业和批次，并处理选科不符项')
    }
    applyPlan(await submitPlan(currentPlanId.value))
    ElMessage.success('方案已模拟确认')
    await loadPlans()
  } finally {
    saving.value = false
  }
}

async function removePlan() {
  if (!(await ensureLogin('登录后才能删除志愿方案'))) {
    return
  }
  try {
    await ElMessageBox.confirm('确定删除该草稿方案及其全部志愿吗？', '删除方案', { type: 'warning' })
  } catch (e) {
    return
  }
  if (saving.value || !planEditable.value) return
  saving.value = true
  try {
    await deletePlan(currentPlanId.value)
    onNewPlan()
  } finally {
    saving.value = false
  }
  await loadPlans()
  ElMessage.success('方案已删除')
}

async function recompute() {
  if (!(await ensureLogin('登录后才能重新评估志愿方案'))) {
    return
  }
  if (saving.value || !planEditable.value || !validatePlan()) return
  saving.value = true
  try {
    if (!(await persistPlanContextIfChanged())) {
      applyPlan(await recomputePlan(currentPlanId.value))
    }
    ElMessage.success('已重新评估全部志愿')
    await loadPlans()
  } finally {
    saving.value = false
  }
}

async function openItemDialog(item) {
  if (!auth.isLoggedIn) {
    ensureLogin('登录后才能添加或编辑志愿')
    return
  }
  editingItemId.value = item ? item.id : null
  ++majorSearch
  ++schoolSearch
  majorLoading.value = schoolLoading.value = false
  Object.assign(itemForm, { ...targetFields(item), remark: item?.remark || '' })
  schoolOptions.value = item?.schoolName ? [item.schoolName] : []
  majorOptions.value = []
  dialogVisible.value = true
  if (itemForm.schoolName) searchMajors()
  await loadItemFilterOptions()
}

let majorSearch = 0
let schoolSearch = 0
async function searchSchools(keyword) {
  const seq = ++schoolSearch
  schoolLoading.value = false
  schoolOptions.value = []
  if (!keyword || !keyword.trim()) return
  schoolLoading.value = true
  try {
    const data = await getUniversityPage({ keyword: keyword.trim(), page: 1, size: 20 })
    if (seq === schoolSearch) schoolOptions.value = (data.records || []).map((r) => r.schoolName)
  } finally {
    if (seq === schoolSearch) schoolLoading.value = false
  }
}

function changeSchool(name) {
  majorSearch++
  majorOptions.value = []
  majorLoading.value = false
  Object.assign(itemForm, targetFields({ schoolName: name }))
  if (name) searchMajors()
}

function chooseMajor(key) {
  const plan = majorOptions.value.find(m => m.key === key)?.row
  if (plan?.schoolName) Object.assign(itemForm, targetFields(plan))
  else Object.assign(itemForm, targetFields({
    schoolName: itemForm.schoolName, schoolCode: itemForm.schoolCode, majorName: plan?.majorName || key
  }))
}

async function searchMajors(keyword = '') {
  const seq = ++majorSearch
  const schoolName = itemForm.schoolName?.trim()
  const term = keyword.trim() || undefined
  majorOptions.value = []
  if (!schoolName && !term) {
    majorLoading.value = false
    return
  }
  majorLoading.value = true
  const params = {
    province: planForm.province || undefined,
    examYear: itemFilterYear() || undefined,
    category: planForm.category || undefined,
    page: 1, size: 50
  }
  try {
    const data = schoolName
      ? await getMajorPlans({ ...params, schoolName, majorKeyword: term })
      : await getMajorPage({ ...params, keyword: term })
    if (seq !== majorSearch) return
    majorOptions.value = (data.records || []).map((row, index) => ({
      key: 'target-' + seq + '-' + index, row,
      label: [row.majorName, row.majorCode, row.majorGroup, row.batch,
        row.enrollType, row.subjectRequirement, row.majorNote].filter(Boolean).join(' · ')
    }))
  } finally {
    if (seq === majorSearch) majorLoading.value = false
  }
}

async function saveItem() {
  if (!(await ensureLogin('登录后才能保存志愿'))) {
    return
  }
  if (!itemForm.schoolName || !itemForm.schoolName.trim()) {
    ElMessage.warning('请填写院校名称')
    return
  }
  if (savingItem.value || !validatePlan() || !planEditable.value) return
  savingItem.value = true
  try {
    await persistPlanContextIfChanged()
    const payload = { ...itemForm }
    let data
    if (editingItemId.value) {
      data = await updatePlanItem(currentPlanId.value, editingItemId.value, payload)
    } else {
      data = await addPlanItem(currentPlanId.value, payload)
    }
    detail.value = data
    dialogVisible.value = false
    ElMessage.success('志愿已保存，请查看最新评估和资格提示')
    await loadPlans()
  } finally {
    savingItem.value = false
  }
}

async function removeItem(item) {
  if (!(await ensureLogin('登录后才能删除志愿'))) {
    return
  }
  try {
    await ElMessageBox.confirm(`确定删除志愿「${item.schoolName} ${item.majorName || ''}」吗？`, '删除志愿', { type: 'warning' })
  } catch (e) {
    return
  }
  await writeItems(id => deletePlanItem(id, item.id), '志愿已删除', true)
}

async function move(index, offset) {
  if (!(await ensureLogin('登录后才能调整志愿顺序'))) {
    return
  }
  const target = index + offset
  if (target < 0 || target >= items.value.length) return
  const list = [...items.value]
  const [moved] = list.splice(index, 1)
  list.splice(target, 0, moved)
  await persistOrder(list.map((x) => x.id))
}

function onDragStart(index) {
  dragIndex.value = index
}

async function onDrop(index) {
  if (dragIndex.value < 0 || dragIndex.value === index) {
    dragIndex.value = -1
    return
  }
  const list = [...items.value]
  const [moved] = list.splice(dragIndex.value, 1)
  list.splice(index, 0, moved)
  dragIndex.value = -1
  await persistOrder(list.map((x) => x.id))
}

async function persistOrder(itemIds) {
  if (!(await ensureLogin('登录后才能调整志愿顺序'))) {
    return
  }
  await writeItems(id => sortPlanItems(id, itemIds), '志愿顺序已更新')
}

// 排序、删除与切换方案共用互斥状态。保留尚未保存的表单修改。
async function writeItems(write, message, refresh = false) {
  if (!planEditable.value || saving.value || savingItem.value || loadingDetail.value) return
  const id = currentPlanId.value
  saving.value = true
  try {
    const result = await write(id)
    if (currentPlanId.value !== id || result.id !== id) return
    detail.value = result
    if (refresh) await loadPlans()
    ElMessage.success(message)
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  if (auth.isLoggedIn) {
    if (isParent.value) listMyStudents().then(data => { students.value = data })
    loadPlans()
  }
})
</script>

<style scoped>
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.plan-card {
  margin-bottom: 16px;
}
.guest-tip {
  margin-bottom: 12px;
}
.parent-tip {
  margin-bottom: 12px;
}
.parent-link {
  color: #409eff;
  margin: 0 2px;
}
.plan-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.plan-item {
  border: 1px solid #e4e7ed;
  border-radius: 6px;
  padding: 8px 10px;
  cursor: pointer;
  transition: all 0.15s;
}
.plan-item:hover {
  border-color: #409eff;
}
.plan-item.active {
  border-color: #409eff;
  background: #ecf5ff;
}
.plan-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-weight: 600;
  font-size: 14px;
}
.plan-meta {
  color: #909399;
  font-size: 12px;
  margin-top: 4px;
}
.risk {
  color: #e6a23c;
  margin-left: 6px;
}
.form-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 8px;
}
.volunteer-card {
  min-height: 520px;
}
.gradient-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.risk-label {
  color: #606266;
  font-size: 13px;
  margin-left: 6px;
}
.volunteer-list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.volunteer-item {
  display: block;
  padding: 8px 10px;
  border: 1px solid #e4e7ed;
  border-radius: 6px;
  margin-bottom: 8px;
  background: #fff;
}
.vol-row {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
}
.volunteer-item.dragging {
  opacity: 0.5;
}
.drag-handle {
  color: #c0c4cc;
  font-size: 14px;
  cursor: grab;
}
.order {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: #f0f2f5;
  color: #606266;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  font-weight: 600;
  flex-shrink: 0;
}
.order-chong {
  background: #fef0f0;
  color: #f56c6c;
}
.order-wen {
  background: #fdf6ec;
  color: #e6a23c;
}
.order-bao {
  background: #f0f9eb;
  color: #67c23a;
}
.vol-info {
  flex: 1;
  min-width: 0;
}
.vol-school {
  font-weight: 600;
  font-size: 14px;
  color: #303133;
}
.group {
  color: #909399;
  font-size: 12px;
  font-weight: normal;
  margin-left: 4px;
}
.vol-major {
  color: #909399;
  font-size: 12px;
  margin-top: 2px;
  overflow-wrap: anywhere;
}
.vol-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 10px;
  margin-top: 4px;
  font-size: 12px;
}
.vol-meta .muted {
  color: #909399;
}
.vol-detail {
  margin-top: 8px;
  padding: 8px 12px 8px 44px;
  border-top: 1px dashed #e4e7ed;
  border-radius: 4px;
  background: #fafafa;
}
.chevron {
  flex-shrink: 0;
  width: 14px;
  color: #c0c4cc;
  font-size: 18px;
  line-height: 1;
  text-align: center;
  transition: transform 0.15s;
}
.chevron.open {
  transform: rotate(90deg);
  color: #409eff;
}
.vol-eval {
  width: 148px;
  flex-shrink: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 2px 6px;
  text-align: right;
}
.vol-eval .predicted {
  flex-basis: 100%;
}
.prob {
  color: #303133;
  font-weight: 600;
  font-size: 13px;
}
.muted {
  color: #c0c4cc;
}
.predicted {
  color: #909399;
  font-size: 11px;
}
.ops {
  flex-shrink: 0;
  display: flex;
  align-items: center;
}
.ops :deep(.el-button + .el-button) {
  margin-left: 6px;
}
.plan-form :deep(.el-form-item) {
  margin-bottom: 12px;
}
.plan-form :deep(.el-input-number),
.plan-form :deep(.el-select) {
  width: 100%;
}
.tips-box {
  margin-top: 12px;
  padding: 8px 12px;
  border: 1px solid #faecd8;
  border-left: 3px solid #e6a23c;
  border-radius: 4px;
  background: #fdf6ec;
  font-size: 13px;
  line-height: 1.6;
  color: #8a5a12;
}
.tips-head {
  font-weight: 600;
}
.tips-line {
  margin-top: 2px;
}
@media (max-width: 1200px) {
  .vol-row {
    flex-wrap: wrap;
  }
  .vol-info {
    flex-basis: 240px;
  }
  .ops {
    margin-left: auto;
  }
}
</style>
