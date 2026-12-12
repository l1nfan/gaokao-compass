<template>
  <div>
    <el-card class="filter-card">
      <template #header>
        <div class="card-title">一分一段与批次控制线</div>
      </template>
      <el-form :model="query" inline label-width="70px" @submit.prevent>
        <el-form-item label="考生省份">
          <el-select v-model="query.province" placeholder="请选择" style="width: 120px" @change="onScopeChange">
            <el-option v-for="o in options.provinces" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="年份">
          <el-select v-model="query.examYear" placeholder="请选择" style="width: 110px" @change="onScopeChange">
            <el-option v-for="o in options.years" :key="o.value" :label="o.value + ' 年'" :value="Number(o.value)" />
          </el-select>
        </el-form-item>
        <el-form-item label="科类">
          <el-select v-model="query.category" placeholder="请选择" style="width: 120px" @change="onScopeChange">
            <el-option v-for="o in options.categories" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="refreshAll()">查询</el-button>
        </el-form-item>
      </el-form>
      <el-alert v-if="!loading && !query.category" type="info" :closable="false"
                title="该省份和年份暂无一分一段数据，请切换年份或省份。" />
      <el-alert v-else-if="!loading && controlsOnly" type="info" :closable="false"
                title="该年份和科类仅收录批次控制线，暂无一分一段表，无法换算分数与位次。" />
      <el-alert v-else-if="!loading && controlSource && query.province === '新疆'" type="info" :closable="false"
                title="批次控制线按计划类型列出。现有分段未标明计划类型，请用考试机构公布的本人位次填报。" />
      <div class="control-lines" v-if="controlLines.length">
        <span class="cl-label">批次控制线</span>
        <el-tag v-for="c in controlLines" :key="c.batch" type="warning" effect="plain" class="cl-tag">
          {{ controlLineLabel(c) }}
        </el-tag>
        <el-link v-if="controlSource" :href="controlSource" target="_blank" rel="noopener noreferrer" type="primary">
          查看控制线来源
        </el-link>
      </div>
    </el-card>

    <el-row v-if="!controlsOnly" :gutter="16">
      <el-col v-for="card in conversions" :key="card.field" :span="24" :md="12">
        <el-card class="convert-card">
          <template #header>
            <div class="table-header">
              <span>{{ card.source }}查{{ card.target }}</span>
              <span class="last-query" role="status">
                <template v-if="card.last && card.last.value !== card.value">上次查询 {{ card.last.value }} {{ card.unit }}</template>
                <template v-else-if="card.failed">本次查询未成功</template>
              </span>
            </div>
          </template>
          <div class="convert-row">
            <el-input-number v-model="card.value" :min="card.field === 'score' ? 0 : 1"
                             :max="card.field === 'score' ? maxScoreFor(query.province) : undefined" :controls="false"
                             :placeholder="'输入' + card.source" @keyup.enter="convert(card)" />
            <span class="unit">{{ card.unit }}</span>
            <el-button type="primary" :disabled="!scopeReady" :loading="card.loading" @click="convert(card)">
              查询{{ card.target }}
            </el-button>
          </div>
          <el-descriptions :column="2" border class="result" :aria-busy="card.loading">
            <el-descriptions-item v-for="[label, key] in card.fields" :key="key" :label="label">
              {{ card.last ? display(card.last.data[key], key === 'batch' ? '暂无' : '未公布') : '—' }}
            </el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>
    </el-row>

    <el-card v-if="!controlsOnly">
      <template #header>
        <div class="table-header">
          <span>一分一段表 <span class="sub">{{ tableScope.province }} {{ tableScope.examYear }} {{ tableScope.category }}</span></span>
          <el-tag size="small" type="info" effect="plain">共 {{ total }} 个分数段</el-tag>
        </div>
      </template>
      <el-table :data="records" v-loading="loading" border stripe max-height="620">
        <el-table-column label="分数段" width="110">
          <template #default="{ row }">{{ display(row.score) }}</template>
        </el-table-column>
        <el-table-column label="位次区间" width="130">
          <template #default="{ row }">{{ display(row.rankRange) }}</template>
        </el-table-column>
        <el-table-column label="本段人数" width="100">
          <template #default="{ row }">{{ display(row.segmentCount) }}</template>
        </el-table-column>
        <el-table-column label="累计人数（最低位次）" width="180">
          <template #default="{ row }">{{ display(row.cumulativeCount) }}</template>
        </el-table-column>
        <el-table-column label="批次" width="110">
          <template #default="{ row }">{{ display(row.batch, '暂无') }}</template>
        </el-table-column>
        <el-table-column label="批次线" width="90">
          <template #default="{ row }">{{ display(row.controlLine) }}</template>
        </el-table-column>
        <el-table-column label="往年同位次分数" min-width="280">
          <template #default="{ row }">
            <div v-if="historicalScores(row.historicalScore).length" class="historical-list">
              <span v-for="h in historicalScores(row.historicalScore)" :key="h.year" class="historical-item">
                <span class="historical-year">{{ h.year }}</span>
                <b>{{ h.score }}</b><span class="historical-unit">分</span>
              </span>
            </div>
            <span v-else class="muted">暂无</span>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <SearchPagination v-model:current-page="page" v-model:page-size="size" :total="total"
                       :page-sizes="[20, 50, 100]"
                       @current-change="loadTable" @size-change="onSizeChange" />
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { defaultYear } from '../composables/useExamScope'
import SearchPagination from '../components/SearchPagination.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getControlLines, getRankingPage, getRankingOptions, getRankToScore, getScoreToRank
} from '../api/data'
import { display } from '../utils/format'
import { maxScoreFor } from '../utils/score'

const options = reactive({ provinces: [], years: [], categories: [], batches: [] })
const query = reactive({ province: '广东', examYear: defaultYear, category: '物理类' })
const tableScope = ref({ ...query })
const controlLines = ref([])
// 科类的 count 只统计一分一段，控制线单独入库，不可据此推算位次。
const controlsOnly = computed(() => options.categories.find(o => o.value === query.category)?.count === 0)
const controlSource = computed(() => controlLines.value.find(c => c.sourceUrl?.startsWith('https://'))?.sourceUrl)

const page = ref(1)
const size = ref(20)
const total = ref(0)
const records = ref([])
const loading = ref(false)

const scopeReady = ref(false)
let scopeSeq = 0
let tableSeq = 0
let controlSeq = 0
const conversions = reactive([
  {
    field: 'score', value: 600, source: '分数', target: '位次', unit: '分', lookup: getScoreToRank,
    fields: [['分数段', 'score'], ['位次区间', 'rankRange'], ['最低位次', 'cumulativeCount'],
      ['本段人数', 'segmentCount'], ['批次', 'batch'], ['批次线', 'controlLine']]
  },
  {
    field: 'rank', value: 10000, source: '位次', target: '分数', unit: '名', lookup: getRankToScore,
    fields: [['对应分数段', 'score'], ['位次区间', 'rankRange'], ['本段人数', 'segmentCount'],
      ['累计人数', 'cumulativeCount'], ['批次', 'batch'], ['批次线', 'controlLine']]
  }
].map(card => ({ ...card, seq: 0, last: null, loading: false, failed: false })))

// 编辑仅取消在途请求，已完成的结果始终和当时的输入一起显示。
function cancelConversion(card) {
  card.seq++
  card.loading = false
  card.failed = false
}
for (const card of conversions) {
  watch(() => card.value, () => cancelConversion(card), { flush: 'sync' })
}

async function loadOptions(seq) {
  const data = await getRankingOptions({
    province: query.province,
    examYear: query.examYear
  })
  if (seq !== scopeSeq) return
  Object.assign(options, {
    provinces: data.provinces || [],
    years: data.years || [],
    categories: data.categories || [],
    batches: data.batches || []
  })
  if (!options.categories.some((o) => o.value === query.category)) {
    query.category = options.categories[0]?.value || ''
  }
}

async function loadControlLines() {
  const seq = ++controlSeq
  const request = { ...query }
  try {
    const data = await getControlLines(request)
    if (seq === controlSeq) {
      controlLines.value = data || []
    }
  } catch (e) {
    if (seq === controlSeq) {
      controlLines.value = []
    }
  }
}

async function loadTable() {
  if (!scopeReady.value) return
  const seq = ++tableSeq
  const request = { ...query, page: page.value, size: size.value }
  loading.value = true
  try {
    const data = await getRankingPage(request)
    if (seq !== tableSeq) return
    tableScope.value = request
    records.value = data.records || []
    total.value = data.total || 0
  } catch {
    if (seq === tableSeq) clearTable()
  } finally {
    if (seq === tableSeq) {
      loading.value = false
    }
  }
}

/** 批次控制线标签：控制线缺失时显示“未公布”，避免出现只有“分”字的空白。 */
function controlLineLabel(item) {
  const batch = display(item.batch, '该批次')
  const line = display(item.controlLine, '')
  return line === '' ? `${batch} 未公布` : `${batch} ${line} 分`
}

function clearTable() {
  records.value = []
  total.value = 0
  tableScope.value = { ...query }
}

async function refreshAll(scopeChanged = false) {
  // 在等待新选项时就让上一范围的请求失效，避免旧记录与新表头同时出现。
  const seq = ++scopeSeq
  tableSeq++
  controlSeq++
  for (const card of conversions) {
    cancelConversion(card)
    if (scopeChanged) card.last = null
  }
  scopeReady.value = false
  loading.value = true
  if (scopeChanged) controlLines.value = []
  page.value = 1
  try {
    await loadOptions(seq)
  } catch {
    if (seq === scopeSeq) {
      clearTable()
      loading.value = false
    }
    return
  }
  if (seq !== scopeSeq) return
  if (!query.category || controlsOnly.value) {
    clearTable()
    if (controlsOnly.value) await loadControlLines()
    if (seq === scopeSeq) loading.value = false
    return
  }
  scopeReady.value = true
  const tasks = [loadControlLines(), loadTable()]
  for (const card of conversions) {
    if (card.value != null) tasks.push(convert(card))
  }
  await Promise.allSettled(tasks)
}

function onScopeChange() {
  refreshAll(true)
}

function onSizeChange() {
  page.value = 1
  loadTable()
}

async function convert(card) {
  if (!scopeReady.value || card.loading) return
  const { value, field } = card
  if (!Number.isInteger(value) || (field === 'rank' && value < 1)) {
    ElMessage.warning(field === 'score' ? '请输入整数分数' : '请输入大于零的整数位次')
    return
  }
  const seq = ++card.seq
  card.loading = true
  card.failed = false
  try {
    const data = await card.lookup({ ...query, [field]: value })
    if (seq === card.seq) card.last = data ? { value, data } : null
  } catch {
    if (seq === card.seq) card.failed = true
  } finally {
    if (seq === card.seq) card.loading = false
  }
}

/** 把“585分(2024) 587分(2023)”解析成结构化年份分数，便于分行/标签展示。 */
function historicalScores(value) {
  if (!value) return []
  const result = []
  const pattern = /(\d{1,3}(?:\s*[-~～—–至]\s*\d{1,3})?)\s*分\s*[(（](\d{4})[)）]/g
  let match
  const text = String(value)
  while ((match = pattern.exec(text)) !== null) {
    result.push({ score: match[1], year: match[2] })
  }
  return result
}

onMounted(async () => {
  await refreshAll()
})
</script>

<style scoped>
.filter-card {
  margin-bottom: 16px;
}
.card-title {
  font-size: 16px;
  font-weight: 600;
}
.sub {
  color: #909399;
  font-size: 12px;
  font-weight: normal;
  margin-left: 6px;
}
.control-lines {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.cl-label {
  color: #606266;
  font-size: 13px;
}
.cl-tag {
  margin-right: 4px;
}
.convert-card {
  margin-bottom: 16px;
  min-height: 250px;
}
.last-query {
  font-size: 13px;
  color: var(--el-text-color-regular);
  white-space: nowrap;
}
.convert-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}
.convert-row .el-input-number {
  width: 140px;
  min-width: 0;
}
.convert-row .el-button {
  width: 110px;
}
.unit {
  color: #909399;
  font-size: 13px;
}
.result {
  margin-top: 8px;
  min-height: 150px;
}
.result :deep(table) {
  width: 100%;
  table-layout: fixed;
}
.result :deep(.el-descriptions__table.is-bordered .el-descriptions__cell) {
  padding-inline: 6px;
  overflow-wrap: anywhere;
}
/* 六位数的位次区间需要比其他列更宽。 */
.result :deep(.el-descriptions__cell:nth-child(4)) {
  width: 30%;
}
@media (max-width: 535px) {
  .result :deep(.el-descriptions__table.is-bordered .el-descriptions__cell) {
    font-size: 13px;
    padding: 4px;
    height: 56px;
    word-break: break-all;
  }
  .result :deep(.el-descriptions__cell:nth-child(4)) {
    width: 34%;
  }
}
.historical-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}
.historical-item {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 2px 7px;
  border-radius: 4px;
  background: #f4f8ff;
  color: #409eff;
  font-size: 12px;
  line-height: 1.5;
  white-space: nowrap;
}
.historical-year {
  color: #909399;
  font-size: 11px;
}
.historical-unit {
  color: #909399;
}
.muted {
  color: #c0c4cc;
}
.table-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
