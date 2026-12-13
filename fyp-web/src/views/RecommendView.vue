<template>
  <div>
    <el-card class="pref-card">
      <template #header>
        <div class="card-header">
          <span>智能志愿推荐 <span class="sub">（模块8 · 结合考生档案与偏好，由概率内核生成冲稳保清单）</span></span>
          <div>
            <el-button v-if="auth.isLoggedIn" size="small" @click="refreshProfile">读取考生档案</el-button>
            <el-button size="small" type="primary" :loading="generating" :disabled="loadingScope || !!rankingHint" @click="generate()">生成推荐</el-button>
          </div>
        </div>
      </template>
      <div v-if="aiEnabled" class="ai-entry">
        <div class="ai-entry-head">
          <div>
            <span class="ai-badge">✨ AI</span>
            <b>帮我填条件</b>
            <span class="sub">用一句话描述需求；推荐和概率仍由系统概率引擎计算</span>
          </div>
          <el-button link type="primary" class="ai-toggle" @click="aiOpen = !aiOpen">
            {{ aiOpen ? '收起' : '展开' }}
          </el-button>
        </div>
        <div v-if="aiOpen" class="ai-entry-body">
          <el-input v-model="aiText" type="textarea" :rows="2" maxlength="500" show-word-limit
                    placeholder="例如：广东物理类 600 分，位次 3 万左右，想学计算机，优先省内，冲稳保各 6 个，不要中外合作" />
          <div class="ai-entry-actions">
            <span class="ai-privacy">解析时会向 DeepSeek 发送需求描述和筛选条件。系统会尝试遮蔽个人信息，请勿填写姓名、联系方式或证件号码。</span>
            <el-button size="small" @click="aiOpen = false">取消</el-button>
            <el-button size="small" type="primary" :loading="aiParsing" @click="parseIntent">解析条件</el-button>
          </div>
          <el-alert v-if="aiIntentError" type="warning" :closable="false" show-icon :title="aiIntentError" />
          <div v-if="aiParsed" class="ai-parse-result">
            <div class="ai-parse-reply">{{ aiParsed.reply }}</div>
            <div class="ai-tags">
              <el-tag v-for="item in aiParsed.recognized" :key="item" size="small" type="success" effect="plain">
                {{ item }}
              </el-tag>
            </div>
            <el-alert v-if="aiParsed.unsupported?.length" type="info" :closable="false" show-icon
                      :title="`暂不支持：${aiParsed.unsupported.join('；')}`" />
            <el-button type="primary" size="small" @click="applyAiIntent">按这些条件生成</el-button>
          </div>
        </div>
      </div>
      <el-form :model="form" inline label-width="76px" size="small">
        <el-form-item v-if="auth.role === 'PARENT'" label="绑定考生">
          <el-select v-model="form.studentUserId" placeholder="请选择考生" style="width: 155px" @change="changeStudent">
            <el-option v-for="s in students" :key="s.studentUserId" :value="s.studentUserId"
                       :label="s.username + (s.profile?.realName ? ' · ' + s.profile.realName : '')" />
          </el-select>
          <router-link v-if="!students.length" to="/parent">去绑定考生</router-link>
        </el-form-item>
        <el-form-item label="考生省份">
          <el-select v-model="form.province" clearable style="width: 110px" placeholder="请选择"
                     @change="onProvinceChange">
            <el-option v-for="p in provinces" :key="p" :label="p" :value="p" />
          </el-select>
        </el-form-item>
        <el-form-item label="参考年份">
          <el-select v-model="form.examYear" style="width: 100px" @change="onProvinceChange">
            <el-option v-for="y in selectableYears" :key="y" :label="y + ' 年'" :value="y" />
          </el-select>
        </el-form-item>
        <el-form-item label="科类">
          <el-select v-model="form.category" style="width: 110px" placeholder="请选择"
                     @change="onCategoryChange">
            <el-option v-for="c in categoryOptions" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="分数">
          <el-input-number v-model="form.score" :min="0" :max="maxScoreFor(form.province)" :controls="false"
                           style="width: 100px" @update:model-value="form.rank = null" />
        </el-form-item>
        <el-form-item label="位次">
          <el-input-number v-model="form.rank" :min="1" :controls="false" style="width: 110px"
                           :placeholder="rankingHint ? '请填实际位次' : ''" />
        </el-form-item>
        <el-form-item label="考生选科">
          <SubjectChoice v-model="form.subjectChoice" :category="form.category" style="width:240px" />
        </el-form-item>
        <el-form-item label="学费上限">
          <el-input-number v-model="form.maxTuition" :min="0" :max="1000000" :controls="false" :precision="0"
                           style="width: 110px" placeholder="元/年" />
        </el-form-item>
        <el-form-item v-if="auth.isLoggedIn" label="家庭偏好">
          <el-checkbox v-model="form.usePreferences">未指定时采用档案中的地域、专业与学费上限</el-checkbox>
        </el-form-item>
        <el-form-item label="专业倾向">
          <el-select v-model="form.majorKeyword" filterable clearable remote allow-create default-first-option
                     :remote-method="searchMajors" :loading="majorLoading"
                     placeholder="选择或输入专业" style="width: 150px">
            <el-option v-for="m in majorOptions" :key="m" :label="m" :value="m" />
          </el-select>
        </el-form-item>
        <el-form-item label="院校倾向">
          <el-select v-model="form.schoolKeyword" filterable clearable remote allow-create default-first-option
                     :remote-method="searchSchools" :loading="schoolLoading"
                     placeholder="选择或输入院校" style="width: 150px">
            <el-option v-for="s in schoolOptions" :key="s" :label="s" :value="s" />
          </el-select>
        </el-form-item>
        <el-form-item label="地域偏好">
          <el-select v-model="form.schoolProvince" clearable style="width: 110px" placeholder="不限">
            <el-option v-for="p in provinces" :key="p" :label="p" :value="p" />
          </el-select>
        </el-form-item>
        <el-form-item label="批次">
          <el-select v-model="form.batch" clearable placeholder="不限" style="width: 130px">
            <el-option v-for="b in batchOptions" :key="b" :label="b" :value="b" />
          </el-select>
        </el-form-item>
        <el-form-item label="招生类型">
          <el-input v-model.trim="form.enrollType" clearable placeholder="完整名称，如普通类" style="width: 158px" />
        </el-form-item>
        <el-form-item label="层次">
          <el-checkbox v-model="only985">985</el-checkbox>
          <el-checkbox v-model="only211">211</el-checkbox>
        </el-form-item>
        <el-form-item label="过滤">
          <el-checkbox v-model="form.excludeSpecial">排除中外合作/国际班</el-checkbox>
        </el-form-item>
        <el-form-item label="每档数量">
          <el-input-number v-model="form.limitPerLayer" placeholder="系统默认" :min="1" :max="30" :step="1" style="width: 130px" />
        </el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" show-icon
                title="修改条件后自动更新推荐。系统按考生选科排除已知不符合要求的专业，资格待核验的项目请查阅招生章程。" />
      <el-alert v-if="rankingHint" type="warning" :closable="false" show-icon class="guest-tip"
                :title="rankingHint" />
      <el-alert v-if="unavailableYear" type="warning" :closable="false" show-icon class="guest-tip"
                :title="`当前没有 ${form.examYear} 年数据，已保留考生年份和成绩。可手动选择参考年份，切换后会清空原位次。`" />
      <el-alert v-if="!auth.isLoggedIn" type="warning" :closable="false" show-icon class="guest-tip"
                title="游客体验：填写分数/位次后可直接生成推荐；加入志愿表需要登录或注册。" />
    </el-card>

    <el-card v-if="result" class="result-card" :aria-busy="generating">
      <template #header>
        <div class="card-header">
          <span>
            {{ stale ? '上次推荐' : '推荐结果' }} · 考生 {{ result.candidate.province }} {{ result.candidate.examYear }} {{ result.candidate.category }}
            {{ result.candidate.score ?? '—' }} 分 / {{ result.candidate.rank }} 位
          </span>
          <span v-if="stale" role="status" class="update-status">{{ updateStatus }}</span>
          <span v-else class="sub">{{ result.referenceOnly ? '历史项目' : '当年计划' }} {{ result.candidatePool }} 项，符合筛选条件 {{ result.matchedCount }} 项</span>
          <ScoreSimulator v-if="hasAssessments" :disabled="stale" :result="result" @apply="applySimulatedScore" />
        </div>
      </template>
      <el-alert v-if="result.referenceOnly" type="warning" show-icon :closable="false" class="history-note"
                title="暂无当年招生计划。以下分档和概率仅模拟历史门槛，请另行核实当年招生资格、专业组与批次。" />
      <el-alert v-if="result.historyMappingNote" type="warning" show-icon :closable="false"
                :title="result.historyMappingNote" class="history-note" />
      <el-alert v-if="result.historyNote" type="warning" show-icon :closable="false"
                :title="result.historyNote" class="history-note" />
      <el-alert v-if="result.cityFallbackNote" type="warning" show-icon :closable="false"
                :title="result.cityFallbackNote" class="history-note" />
      <el-alert v-if="preferencesText" type="success" show-icon :closable="false"
                :title="preferencesText" class="history-note" />
      <p class="result-meta">
        {{ result.candidate.subjectChoice || '选科未填写' }} · 选科冲突已排除 {{ result.excludedBySubjects ?? 0 }} 项
        · 待评估 {{ result.pendingCount ?? 0 }} 项
      </p>
      <div v-if="aiEnabled && result.matchedCount !== 0" class="ai-explain-card">
        <div class="ai-explain-head">
          <div>
            <span class="ai-badge">✨ AI</span>
            <b>解读本次结果</b>
            <span class="sub">解读时会向 DeepSeek 发送成绩、偏好和推荐摘要</span>
          </div>
          <el-button size="small" type="primary" plain :disabled="stale" :loading="aiExplaining" @click="explainResult">
            {{ aiExplain ? '重新解读' : '生成解读' }}
          </el-button>
        </div>
        <el-alert v-if="aiExplainError" type="warning" :closable="false" show-icon :title="aiExplainError" />
        <div v-if="aiExplain" class="ai-explain-body">
          <p class="ai-summary">{{ aiExplain.summary }}</p>
          <p v-if="aiExplain.positioning" class="ai-positioning">{{ aiExplain.positioning }}</p>
          <div v-for="layer in aiExplain.layerInsights" :key="layer.label" class="ai-insight">
            <b>{{ layer.label }}：</b>{{ layer.insight }}
          </div>
          <div v-if="aiExplain.suggestions?.length" class="ai-suggestions">
            <div class="ai-section-title">可尝试的调整</div>
            <div v-for="(s, i) in aiExplain.suggestions" :key="i" class="ai-suggestion">
              <b>{{ s.title }}</b>
              <span>{{ s.detail }}</span>
            </div>
          </div>
          <div v-if="aiExplain.dataNotes?.length" class="ai-data-notes">
            数据说明：{{ aiExplain.dataNotes.join('；') }}
          </div>
          <div class="ai-disclaimer">{{ aiExplain.disclaimer }}</div>
        </div>
      </div>
      <p v-if="result.matchedCount === 0">已收录的当年计划中没有符合条件的项目，可放宽筛选条件或查看下方历史记录。</p>
      <el-row v-else :gutter="16">
        <el-col v-for="layer in layerCards" :key="layer.key" :xs="24" :sm="layer.key === 'pending' ? 24 : 8">
          <el-card class="layer-card" :class="'layer-' + layer.key">
            <template #header>
              <div class="layer-header">
                <span class="layer-label">{{ layer.label }}</span>
                <span class="layer-count">{{ layer.data.count }} 个</span>
              </div>
            </template>
            <el-empty v-if="layer.data.count === 0" description="暂无该档推荐" :image-size="50" />
            <div v-for="(item, index) in layer.data.items" :key="layer.key + index" class="rec-item">
              <div class="rec-title">
                <b>{{ item.schoolName }}</b>
                <el-tag v-if="Number(item.is985) === 1" size="small" type="danger">985</el-tag>
                <el-tag v-if="Number(item.is211) === 1" size="small" type="warning">211</el-tag>
                <el-tag v-if="item.bucket" size="small" :type="layer.tagType">{{ item.bucket }}</el-tag>
              </div>
              <div class="rec-line">{{ item.majorName }} · {{ item.batch || '—' }} · {{ item.schoolProvince || '—' }}</div>
              <TargetNotes :item="item" />
              <div v-if="item.probabilityPercent != null" class="rec-line">
                {{ item.referenceOnly ? '历史模拟概率' : '模型概率' }}
                <b class="rec-prob">{{ bucketPercent(item.probabilityPercent, item.bucket, item.evidence) }}</b>
                · 预测门槛 {{ item.predictedRank ?? '—' }} 位
                · {{ item.baseYear || '—' }} 年 {{ item.baseMinScore ?? '—' }} 分 / {{ item.baseMinRank ?? '—' }} 位
              </div>
              <div v-else-if="item.baseMinRank != null" class="rec-line">
                最近记录 · {{ item.baseYear }} 年 {{ item.baseMinScore }} 分 / {{ item.baseMinRank }} 位
              </div>
              <div class="rec-actions">
                <el-button size="small" plain :disabled="stale" @click="evidence.open(item, result.candidate)">推荐依据</el-button>
                <el-button size="small" type="primary" plain :disabled="stale || item.eligibility === 'MISMATCH'" @click="openAddDialog(item)">加入志愿表</el-button>
              </div>
            </div>
          </el-card>
        </el-col>
      </el-row>
      <details v-if="result.historicalReferences?.items?.length" class="historical-references"
               :open="result.matchedCount === 0">
        <summary>历史参考 · {{ result.historicalReferences.matchedCount }} 项未匹配到当年计划</summary>
        <p class="result-meta">
          按专业最近一次录取最低位次与考生位次的差距，展示最接近的 {{ result.historicalReferences.count }} 项。
          组号和选科要求均为历史记录，当年招生、学费和报考条件待核实。这些项目不参与分档。
        </p>
        <div v-for="(item, index) in result.historicalReferences.items" :key="index" class="reference-row">
          <div>
            <strong>{{ item.schoolName }} · {{ item.majorName }}</strong>
            <div class="rec-line">
              {{ item.examYear }} 年 · {{ item.category }} · {{ item.batch }}
              <span v-if="item.majorGroup"> · 专业组 {{ item.majorGroup }}</span>
              <span v-if="item.subjectRequirement"> · {{ item.subjectRequirement }}</span>
              <span v-if="item.majorNote"> · {{ item.majorNote }}</span>
            </div>
          </div>
          <span>最低 {{ item.minScore }} 分 / {{ item.minRank }} 位</span>
        </div>
      </details>
    </el-card>
    <el-card v-else class="empty-card" v-loading="generating">
      <el-alert v-if="generating" type="info" :closable="false" show-icon class="err-alert"
                title="正在读取档案与筛选选项，并生成推荐结果，请稍候…" />
      <el-alert v-if="errorHint" type="error" :closable="false" show-icon :title="errorHint" class="err-alert" />
      <el-alert type="info" :closable="false" show-icon class="err-alert"
                title="切换省份、年份或科类后，请重新确认考生选科和位次。" />
      <el-empty description="填写分数或位次后自动生成推荐" :image-size="80" />
    </el-card>

    <RecommendationEvidence v-if="result && !stale" ref="evidence" />
    <el-dialog v-model="addDialogVisible" :close-on-click-modal="!adding" :close-on-press-escape="!adding" :show-close="!adding" title="加入志愿表" width="460px">
      <div class="add-summary">
        将 <b>{{ addItem?.schoolName }}</b> · {{ addItem?.majorName }} 加入方案：
      </div>
      <div class="add-summary">只可加入同一考生、省份、年份、科类、选科和成绩的草稿。新建方案时会一起保存该志愿。</div>
      <el-form label-width="90px" size="small" :disabled="adding">
        <el-form-item label="选择方案">
          <el-select v-model="targetPlanId" clearable placeholder="请选择方案" @change="newPlanName = ''" style="width: 100%">
            <el-option v-for="p in plans" :key="p.id" :label="planLabel(p)"
                       :value="p.id" :disabled="!planMatches(p, result?.candidate)" />
          </el-select>
        </el-form-item>
        <el-form-item label="或新建方案">
          <el-input v-model="newPlanName" @input="targetPlanId = null" placeholder="输入新方案名称，保存时自动创建" />
        </el-form-item>
      </el-form>
      <div v-if="plans.length === 0" class="add-tip">
        还没有方案，可直接填写上方「新建方案」名称，系统会自动创建并加入该志愿。
      </div>
      <template #footer>
        <el-button :disabled="adding" @click="addDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="adding" @click="confirmAdd">确认加入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { provinces, useExamScope, defaultYear } from '../composables/useExamScope'
import TargetNotes from '../components/TargetNotes.vue'
import RecommendationEvidence from '../components/RecommendationEvidence.vue'
import ScoreSimulator from '../components/ScoreSimulator.vue'
import { planMatches, targetFields, recommendationContext, bucketPercent } from '../utils/plan'
import SubjectChoice from '../components/SubjectChoice.vue'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { maxScoreFor } from '../utils/score'
import { ElMessage } from 'element-plus'
import { createPlan, addPlanItem, getRecommendations, listPlans, getAiStatus, parseAiIntent, explainRecommendation } from '../api/recommend'
import { getMyProfile, listMyStudents } from '../api/auth'
import { useAuthStore } from '../stores/auth'
import { useLoginGate } from '../composables/useLoginGate'
import { getMajorFilters, getMajorPage, getScoreFilters, getUniversityPage } from '../api/data'

const students = ref([])
const profileYear = ref(null)
const categoryOptions = ref(['物理类', '历史类', '理科', '文科', '综合'])
const batchOptions = ref([])
const majorOptions = ref([])
const schoolOptions = ref([])
const majorLoading = ref(false)
const schoolLoading = ref(false)

const form = reactive({
  province: '广东', examYear: defaultYear, category: '物理类', score: null, rank: null,
  majorKeyword: '', schoolKeyword: '', schoolProvince: '', batch: '本科批',
  excludeSpecial: true, limitPerLayer: null,
  studentUserId: null, enrollType: '', subjectChoice: '', maxTuition: null, usePreferences: true
})
const { years, scopeCategories, preferredCategory, rankingHint, planYear, priorPlanYear, loadCoverage } =
  useExamScope(form, false)
const unavailableYear = computed(() => !years.value.includes(form.examYear))
const selectableYears = computed(() => [...new Set([profileYear.value, ...years.value].filter(Boolean))])
const only985 = ref(false)
const only211 = ref(false)
const generating = ref(false)
const loadingScope = ref(true)
const stale = ref(false)
const result = ref(null)
const evidence = ref(null)
const hasAssessments = computed(() => ['chong', 'wen', 'bao'].some(key => result.value?.layers?.[key]?.items?.length))
const errorHint = ref('')

// AI 条件解析与结果解读（嵌入当前推荐页，不新增页面）
const aiEnabled = ref(false)
const aiOpen = ref(false)
const aiText = ref('')
const aiParsing = ref(false)
const aiParsed = ref(null)
const aiIntentError = ref('')
const aiExplaining = ref(false)
const aiExplain = ref(null)
const aiExplainError = ref('')
const preferencesText = computed(() => {
  const applied = result.value?.preferencesApplied
  if (!applied) return ''
  const parts = []
  if (applied.provinces?.length) parts.push('意向省份：' + applied.provinces.join('、'))
  if (applied.majors?.length) parts.push('意向专业：' + applied.majors.join('、'))
  if (applied.cities?.length) parts.push('意向城市：' + applied.cities.join('、'))
  if (applied.maxTuition != null) parts.push('学费上限 ' + applied.maxTuition + ' 元/年')
  return parts.length ? '已应用偏好 · ' + parts.join('；') : ''
})

const plans = ref([])
const addDialogVisible = ref(false)
const addItem = ref(null)
const targetPlanId = ref(null)
const newPlanName = ref('')
const adding = ref(false)
const auth = useAuthStore()
const { ensureLogin } = useLoginGate()

const layerCards = computed(() => {
  if (!result.value) return []
  const layers = [
    { key: 'chong', label: '冲', tagType: 'danger', data: result.value.layers.chong },
    { key: 'wen', label: '稳', tagType: 'warning', data: result.value.layers.wen },
    { key: 'bao', label: '保', tagType: 'success', data: result.value.layers.bao }
  ]
  const pending = result.value.layers.pending
  if (pending?.items?.length) {
    if (!layers.some(layer => layer.data?.items?.length)) layers.length = 0
    layers.push({ key: 'pending', label: '待评估', tagType: 'info', data: pending })
  }
  return layers
})

let scopeVersion = 0
let majorVersion = 0
let schoolVersion = 0
// 档案请求单独计数：表单变化会递增 generation，不能用它判断档案是否过期。
let profileVersion = 0
async function loadProfile() {
  const seq = ++profileVersion
  if (!auth.isLoggedIn) {
    return
  }
  try {
    let data
    if (auth.role === 'PARENT') {
      const bound = await listMyStudents()
      if (seq !== profileVersion) return
      students.value = bound || []
      if (!students.value.length) {
        ElMessage.warning('家长账号尚未绑定考生，请先到“绑定的考生”页面绑定')
        return
      }
      if (!students.value.some(s => s.studentUserId === form.studentUserId)) {
        form.studentUserId = students.value.length === 1 ? students.value[0].studentUserId : null
      }
      if (!form.studentUserId) return
      data = students.value.find(s => s.studentUserId === form.studentUserId).profile
      if (!data) {
        ElMessage.warning('已绑定考生尚未填写档案，请让考生先完善档案')
        return
      }
    } else {
      data = await getMyProfile()
    }
    if (seq !== profileVersion) return
    if (data) {
      form.province = data.province || form.province
      profileYear.value = Number(data.examYear) || null
      if (profileYear.value) form.examYear = profileYear.value
      form.category = data.category || form.category
      form.score = data.score ?? null
      form.rank = data.rankNo ?? null
      form.subjectChoice = data.subjectChoice || ''
      form.batch = data.targetBatch || ''
    }
  } catch (e) {
    ElMessage.warning(auth.role === 'PARENT' ? '读取孩子档案失败，请手动填写分数与位次' : '当前账号没有考生档案，请手动填写')
  }
}

async function refreshProfile() {
  await loadProfile()
  await reloadScope(true)
}

async function changeStudent() {
  ++scopeVersion
  // 不跨考生展示上一人的成绩和推荐。
  result.value = null
  profileYear.value = null
  Object.assign(form, { examYear: defaultYear, score: null, rank: null, subjectChoice: '', maxTuition: null, batch: '',
    province: '', category: '', enrollType: '', majorKeyword: '', schoolKeyword: '', schoolProvince: '' })
  aiText.value = ''
  aiParsed.value = null
  await refreshProfile()
}

function filterDataYear() {
  return planYear.value || form.examYear
}

async function planSuggestions(load) {
  const requests = [load(filterDataYear())]
  if (priorPlanYear.value) requests.push(load(priorPlanYear.value))
  const results = await Promise.allSettled(requests)
  return results.filter(r => r.status === 'fulfilled').map(r => r.value)
}

/** 按省份动态加载实际存在的科类（避免选到该省没有的科类）。 */
async function loadCategoryOptions(previous) {
  const version = scopeVersion
  if (unavailableYear.value) {
    categoryOptions.value = form.category ? [form.category] : []
    return
  }
  let options = scopeCategories.value
  if (!options.length) {
    try {
      const data = await getScoreFilters({
        province: form.province || undefined,
        examYear: filterDataYear() || undefined
      })
      if (version !== scopeVersion) return
      options = (data.categories || []).map(o => o.value)
    } catch {
      // 请求失败时保留当前选项，不把用户已选科类清空
      return
    }
  }
  categoryOptions.value = options
  if (!options.includes(form.category)) {
    form.category = preferredCategory(options, previous || form.category)
    form.rank = null
  }
}

/** 加载当前范围的批次。 */
async function loadFilterOptions() {
  const version = scopeVersion
  try {
    const [scoreData, suggestions] = await Promise.all([
      getScoreFilters({ province: form.province || undefined, examYear: filterDataYear() || undefined }),
      planSuggestions(examYear => getMajorFilters({ province: form.province || undefined, examYear }))
    ])
    if (version !== scopeVersion) return
    const batches = [...suggestions, scoreData].flatMap(row => row.batches || [])
    batchOptions.value = [...new Set(batches.map(o => o.value))]
    if (batchOptions.value.length === 0) {
      // 未配置筛选器时保留常用批次可选
      batchOptions.value = ['本科批', '专科批']
    }
  } catch (e) {
    return
  }
  if (form.batch && batchOptions.value.length && !batchOptions.value.includes(form.batch)) {
    form.batch = ''
  }
}

/** 专业倾向下拉：默认加载热门专业，输入关键字时远程搜索。 */
async function searchMajors(keyword) {
  const version = ++majorVersion
  const scope = scopeVersion
  majorLoading.value = true
  try {
    const suggestions = await planSuggestions(examYear => getMajorPage({
      keyword: keyword && keyword.trim() ? keyword.trim() : undefined,
      province: form.province || undefined,
      examYear,
      category: form.category || undefined,
      sortBy: 'schoolCount',
      page: 1,
      size: 50
    }))
    if (scope === scopeVersion && version === majorVersion) {
      const records = suggestions.flatMap(page => page.records || [])
      majorOptions.value = [...new Set(records.map(r => r.majorName))]
    }
  } finally {
    if (version === majorVersion) majorLoading.value = false
  }
}

/** 院校倾向下拉：默认加载综合排名靠前的院校，输入关键字时远程搜索。 */
async function searchSchools(keyword) {
  const version = ++schoolVersion
  schoolLoading.value = true
  try {
    const data = await getUniversityPage({
      keyword: keyword && keyword.trim() ? keyword.trim() : undefined,
      sortBy: 'master',
      page: 1,
      size: 50
    })
    if (version === schoolVersion) schoolOptions.value = (data.records || []).map((r) => r.schoolName)
  } finally {
    if (version === schoolVersion) schoolLoading.value = false
  }
}

async function onCategoryChange() {
  // 位次与科类强相关，切换科类后清空位次（后端会用分数重新换算）
  form.rank = null
  form.subjectChoice = ''
  await reloadScope(false)
}

async function onProvinceChange() {
  // 仅将原科类作为新范围的选择偏好，位次和选科不能跨省或跨年沿用。
  const previous = form.category
  form.rank = null
  form.subjectChoice = ''
  form.category = ''
  categoryOptions.value = []
  await reloadScope(true, previous)
}

async function reloadScope(refreshCategories, previous) {
  const version = ++scopeVersion
  loadingScope.value = true
  clearTimeout(autoTimer)
  batchOptions.value = []
  majorOptions.value = []
  if (refreshCategories) await loadCategoryOptions(previous)
  if (version !== scopeVersion) return
  await Promise.allSettled([loadFilterOptions(), searchMajors()])
  if (version !== scopeVersion) return
  loadingScope.value = false
  if (!validationHint.value) await generate()
}

function buildRecommendRequest() {
  return {
    province: form.province,
    category: form.category,
    examYear: form.examYear,
    score: form.score ?? undefined,
    rank: form.rank ?? undefined,
    enrollType: form.enrollType || undefined,
    studentUserId: form.studentUserId ?? undefined,
    subjectChoice: form.subjectChoice,
    usePreferences: form.usePreferences,
    maxTuition: form.maxTuition ?? undefined,
    majorKeyword: form.majorKeyword || undefined,
    schoolKeyword: form.schoolKeyword || undefined,
    schoolProvince: form.schoolProvince || undefined,
    batch: form.batch || undefined,
    is985: only985.value ? 1 : undefined,
    is211: only211.value ? 1 : undefined,
    excludeSpecial: form.excludeSpecial,
    limitPerLayer: form.limitPerLayer
  }
}

const validationHint = computed(() => {
  if (unavailableYear.value) return '该年份没有数据，请先手动选择参考年份'
  if (auth.role === 'PARENT' && !form.studentUserId) return '请选择已绑定的考生'
  if (!form.province || !form.category || (form.score == null && form.rank == null)) {
    return '请至少填写省份、科类与分数/位次'
  }
  if (categoryOptions.value.length && !categoryOptions.value.includes(form.category)) {
    return '请重新选择当前省份和年份的科类'
  }
  if ([form.score, form.rank, form.limitPerLayer].some(n => n != null && !Number.isInteger(n))) {
    return '分数、位次和每档数量须为整数'
  }
  return rankingHint.value
})
const updateStatus = computed(() => errorHint.value ||
  (rankingHint.value ? '补充位次后自动更新' : validationHint.value) || '正在按新条件更新推荐…')

// 表单变化立即锁定旧结果。连续编辑只提交最后一组条件，手动生成可跳过等待。
let generation = 0
let autoTimer
let pending
function cancelGeneration() {
  clearTimeout(autoTimer)
  pending?.abort()
  generation++
  generating.value = false
}
onBeforeUnmount(() => {
  scopeVersion++
  profileVersion++
  cancelGeneration()
})
watch([form, only985, only211], () => {
  cancelGeneration()
  stale.value = true
  aiExplaining.value = false
  aiParsed.value = null
  errorHint.value = ''
  addDialogVisible.value = false
  if (!loadingScope.value && !validationHint.value) autoTimer = setTimeout(generate, 400)
}, { flush: 'sync' })

async function loadAiStatus() {
  try {
    const data = await getAiStatus()
    aiEnabled.value = data?.enabled === true
  } catch (e) {
    aiEnabled.value = false
  }
}

async function parseIntent() {
  if (!aiText.value.trim()) {
    ElMessage.warning('请先输入一句志愿需求')
    return
  }
  const seq = generation
  aiParsing.value = true
  aiIntentError.value = ''
  aiParsed.value = null
  try {
    const text = aiText.value.trim()
    const parsed = await parseAiIntent(text, buildRecommendRequest())
    if (seq === generation && text === aiText.value.trim()) aiParsed.value = parsed
  } catch (e) {
    aiIntentError.value = e?.message ? String(e.message) : 'AI 解析失败，请稍后重试或手动填写'
  } finally {
    aiParsing.value = false
  }
}

async function applyAiIntent() {
  if (!aiParsed.value?.conditions) {
    return
  }
  const c = aiParsed.value.conditions
  if (['province', 'examYear', 'category'].some(k => c[k] != null && c[k] !== form[k])) {
    form.rank = null
    form.subjectChoice = ''
  }
  for (const key of ['province', 'category', 'examYear', 'score', 'rank', 'majorKeyword',
    'schoolKeyword', 'schoolProvince', 'batch', 'subjectChoice', 'excludeSpecial', 'limitPerLayer']) {
    if (Object.prototype.hasOwnProperty.call(c, key)) {
      form[key] = c[key]
    }
  }
  only985.value = c.is985 === 1
  only211.value = c.is211 === 1
  aiOpen.value = false
  aiParsed.value = null
  aiText.value = ''
  await reloadScope(true)
}

async function explainResult() {
  const current = result.value
  if (!current || stale.value || aiExplaining.value) return
  aiExplaining.value = true
  aiExplainError.value = ''
  try {
    const explanation = await explainRecommendation(current.request)
    if (current === result.value && !stale.value) aiExplain.value = explanation
  } catch (e) {
    if (current === result.value && !stale.value) aiExplainError.value = e?.message || 'AI 解读失败，请稍后重试'
  } finally {
    if (current === result.value) aiExplaining.value = false
  }
}

function applySimulatedScore(score) {
  // 仅更新本页条件。重新换算新位次，不沿用同分段内的原始精确位次。
  form.rank = null
  form.score = score
  return generate()
}

async function generate() {
  clearTimeout(autoTimer)
  if (loadingScope.value || generating.value) return
  if (validationHint.value) {
    ElMessage.warning(validationHint.value)
    return
  }
  const seq = ++generation
  const request = buildRecommendRequest()
  pending = new AbortController()
  stale.value = true
  generating.value = true
  aiExplaining.value = false
  errorHint.value = ''
  try {
    const data = await getRecommendations(request, pending.signal)
    if (seq !== generation) return
    result.value = { ...data, request }
    stale.value = false
    aiExplain.value = null
    aiExplainError.value = ''
  } catch (e) {
    if (seq === generation) errorHint.value = e?.message || '推荐生成失败，请稍后重试'
  } finally {
    if (seq === generation) {
      generating.value = false
      pending = null
    }
  }
}

async function loadPlans() {
  if (!auth.isLoggedIn) {
    plans.value = []
    return
  }
  try {
    plans.value = await listPlans()
  } catch (e) {
    plans.value = []
  }
}

async function openAddDialog(item) {
  const current = result.value
  if (!(await ensureLogin('登录后才能把推荐志愿加入方案'))) {
    return
  }
  addItem.value = item
  newPlanName.value = ''
  await loadPlans()
  if (!current || stale.value || current !== result.value) return
  targetPlanId.value = null
  addDialogVisible.value = true
}

function planLabel(plan) {
  const status = plan.status === 'CONFIRMED' ? '已确认' : planMatches(plan, result.value?.candidate) ? '草稿' : '条件不一致'
  return `${plan.name} · ${plan.province} ${plan.examYear} ${plan.category} · ${plan.rankNo ?? '—'} 位（${status}）`
}

async function confirmAdd() {
  const candidate = result.value?.candidate
  if (!candidate || stale.value) return
  if (!auth.isLoggedIn) {
    await ensureLogin('登录后才能把推荐志愿加入方案')
    return
  }
  if (adding.value) return
  const context = recommendationContext(candidate)
  const firstItem = targetFields(addItem.value)
  const name = newPlanName.value.trim()
  const plan = plans.value.find(p => p.id === targetPlanId.value)
  if (!name && !planMatches(plan, candidate)) {
    ElMessage.warning('请选择匹配的草稿或填写新方案名称')
    return
  }
  adding.value = true
  try {
    if (name) {
      await createPlan({ name, ...context, firstItem })
    } else {
      await addPlanItem(plan.id, { ...firstItem, expectedPlan: context })
    }
    addDialogVisible.value = false
    await loadPlans()
    ElMessage.success('已加入志愿表')
  } finally {
    adding.value = false
  }
}

onMounted(async () => {
  const version = scopeVersion
  await Promise.allSettled([loadAiStatus(), loadCoverage(), searchSchools()])
  if (version === scopeVersion) await loadProfile()
  if (version === scopeVersion) await reloadScope(true)
})
</script>

<style scoped>
.pref-card {
  margin-bottom: 16px;
}
.pref-card .card-header .el-button--primary {
  min-width: 100px;
}
.update-status {
  color: var(--el-color-warning-dark-2);
  font-size: 13px;
}
.guest-tip {
  margin-top: 8px;
}
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}
.sub {
  color: #909399;
  font-size: 12px;
  font-weight: normal;
  margin-left: 6px;
}
.result-meta {
  font-size: 13px;
  color: #606266;
  overflow-wrap: anywhere;
}
.result-card {
  margin-bottom: 16px;
}
.history-note {
  margin-bottom: 12px;
}
.historical-references {
  margin-top: 16px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 6px;
  padding: 14px;
}
.historical-references summary {
  cursor: pointer;
  font-weight: 600;
  color: var(--el-text-color-regular);
}
.reference-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px 18px;
  flex-wrap: wrap;
  font-size: 14px;
  padding: 10px 0;
  border-top: 1px solid var(--el-border-color-lighter);
  overflow-wrap: anywhere;
}
.layer-card {
  min-height: 420px;
}
.layer-pending {
  margin-top: 12px;
  min-height: 0;
}
.layer-chong {
  border-top: 3px solid #f56c6c;
}
.layer-wen {
  border-top: 3px solid #e6a23c;
}
.layer-bao {
  border-top: 3px solid #67c23a;
}
.layer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.layer-label {
  font-weight: 700;
  font-size: 16px;
}
.layer-count {
  color: #909399;
  font-size: 12px;
}
.rec-item {
  padding: 10px 0;
  border-bottom: 1px dashed #ebeef5;
}
.rec-title {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.rec-line {
  color: #606266;
  font-size: 12px;
  margin-top: 4px;
  line-height: 1.6;
}
.rec-prob {
  color: #409eff;
  font-size: 14px;
}
.rec-actions {
  margin-top: 6px;
}
.empty-card {
  min-height: 300px;
}
.add-summary {
  margin-bottom: 12px;
  color: #303133;
}
.add-tip {
  color: #909399;
  font-size: 12px;
}
.ai-entry {
  border: 1px solid #d9ecff;
  background: linear-gradient(135deg, #f5f9ff 0%, #fbfdff 100%);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 14px;
}
.ai-entry-head,
.ai-explain-head {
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
.ai-toggle {
  font-size: 12px;
}
.ai-entry-body {
  margin-top: 10px;
}
.ai-entry-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 8px;
  flex-wrap: wrap;
}
.ai-privacy {
  color: #909399;
  font-size: 12px;
  margin-right: auto;
}
.ai-parse-result {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed #d9ecff;
}
.ai-parse-reply {
  color: #606266;
  font-size: 13px;
  margin-bottom: 8px;
}
.ai-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}
.ai-explain-card {
  border: 1px solid #e1eaf7;
  border-radius: 8px;
  padding: 12px 14px;
  margin: 4px 0 16px;
  background: #fafcff;
}
.ai-explain-body {
  margin-top: 10px;
  color: #606266;
  font-size: 13px;
  line-height: 1.8;
}
.ai-summary {
  color: #303133;
  font-size: 14px;
  margin: 4px 0 8px;
}
.ai-positioning {
  margin: 0 0 8px;
  color: #606266;
}
.ai-insight {
  padding: 3px 0;
}
.ai-suggestions {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed #e1eaf7;
}
.ai-section-title {
  font-weight: 600;
  color: #303133;
  margin-bottom: 4px;
}
.ai-suggestion {
  padding: 3px 0;
}
.ai-suggestion b {
  margin-right: 6px;
  color: #409eff;
}
.ai-data-notes {
  margin-top: 8px;
  color: #909399;
  font-size: 12px;
}
.ai-disclaimer {
  margin-top: 8px;
  color: #a8abb2;
  font-size: 12px;
}
</style>
