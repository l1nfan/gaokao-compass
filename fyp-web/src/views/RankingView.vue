<template>
  <div>
    <el-card class="filter-card">
      <template #header>
        <div class="card-title">一分一段查询 <span class="sub">（模块5 · 分数↔位次双向换算基础数据）</span></div>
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
          <el-button type="primary" @click="refreshAll">查询</el-button>
        </el-form-item>
      </el-form>
      <el-alert v-if="!loading && !query.category" type="info" :closable="false"
                title="该省份和年份暂无一分一段数据，请切换年份或省份。" />
      <div class="control-lines" v-if="controlLines.length">
        <span class="cl-label">批次控制线：</span>
        <el-tag v-for="c in controlLines" :key="c.batch" type="warning" effect="plain" class="cl-tag">
          {{ controlLineLabel(c) }}
        </el-tag>
      </div>
    </el-card>

    <el-row :gutter="16">
      <el-col :span="12">
        <el-card class="convert-card">
          <template #header>分数查位次</template>
          <div class="convert-row">
            <el-input-number v-model="scoreQuery.score" :min="0" :max="maxScoreFor(query.province)" :controls="false"
                             placeholder="输入分数" style="width: 130px" />
            <span class="unit">分</span>
            <el-button type="primary" :disabled="!scopeReady" :loading="scoreQuery.loading" @click="doScoreToRank">查询位次</el-button>
          </div>
          <el-descriptions v-if="scoreQuery.result" :column="2" border class="result">
            <el-descriptions-item label="分数段">{{ display(scoreQuery.result.score) }}</el-descriptions-item>
            <el-descriptions-item label="位次区间">{{ display(scoreQuery.result.rankRange) }}</el-descriptions-item>
            <el-descriptions-item label="最低位次">{{ display(scoreQuery.result.cumulativeCount) }}</el-descriptions-item>
            <el-descriptions-item label="本段人数">{{ display(scoreQuery.result.segmentCount) }}</el-descriptions-item>
            <el-descriptions-item label="批次">{{ display(scoreQuery.result.batch, '暂无') }}</el-descriptions-item>
            <el-descriptions-item label="批次线">{{ display(scoreQuery.result.controlLine) }}</el-descriptions-item>
          </el-descriptions>
          <el-empty v-else description="输入分数后查询全省位次" :image-size="50" />
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card class="convert-card">
          <template #header>位次查分数</template>
          <div class="convert-row">
            <el-input-number v-model="rankQuery.rank" :min="1" :controls="false"
                             placeholder="输入位次" style="width: 140px" />
            <span class="unit">名</span>
            <el-button type="primary" :disabled="!scopeReady" :loading="rankQuery.loading" @click="doRankToScore">查询分数</el-button>
          </div>
          <el-descriptions v-if="rankQuery.result" :column="2" border class="result">
            <el-descriptions-item label="对应分数段">{{ display(rankQuery.result.score) }}</el-descriptions-item>
            <el-descriptions-item label="位次区间">{{ display(rankQuery.result.rankRange) }}</el-descriptions-item>
            <el-descriptions-item label="本段人数">{{ display(rankQuery.result.segmentCount) }}</el-descriptions-item>
            <el-descriptions-item label="累计人数">{{ display(rankQuery.result.cumulativeCount) }}</el-descriptions-item>
            <el-descriptions-item label="批次">{{ display(rankQuery.result.batch, '暂无') }}</el-descriptions-item>
            <el-descriptions-item label="批次线">{{ display(rankQuery.result.controlLine) }}</el-descriptions-item>
          </el-descriptions>
          <el-empty v-else description="输入位次后查询对应分数段" :image-size="50" />
        </el-card>
      </el-col>
    </el-row>

    <el-card>
      <template #header>
        <div class="table-header">
          <span>一分一段表 <span class="sub">{{ query.province }} {{ query.examYear }} {{ query.category }}</span></span>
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
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getControlLines, getRankingPage, getRankingOptions, getRankToScore, getScoreToRank
} from '../api/data'
import { display } from '../utils/format'
import { maxScoreFor } from '../utils/score'

const options = reactive({ provinces: [], years: [], categories: [], batches: [] })
const query = reactive({ province: '广东', examYear: defaultYear, category: '物理类' })
const controlLines = ref([])

const page = ref(1)
const size = ref(20)
const total = ref(0)
const records = ref([])
const loading = ref(false)

const scoreQuery = reactive({ score: 600, result: null, loading: false })
const rankQuery = reactive({ rank: 10000, result: null, loading: false })

const scopeReady = ref(false)
let scopeSeq = 0
let tableSeq = 0
let controlSeq = 0
let scoreSeq = 0
let rankSeq = 0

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
  controlLines.value = []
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
  // 先清空旧科类数据，避免切换科类后旧表格内容继续显示
  records.value = []
  try {
    const data = await getRankingPage(request)
    if (seq !== tableSeq) return
    records.value = data.records || []
    total.value = data.total || 0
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

async function refreshAll() {
  // 在等待新选项时就让上一范围的请求失效，避免旧记录与新表头同时出现。
  const seq = ++scopeSeq
  tableSeq++
  controlSeq++
  scoreSeq++
  rankSeq++
  scopeReady.value = false
  loading.value = true
  records.value = []
  total.value = 0
  controlLines.value = []
  page.value = 1
  scoreQuery.result = null
  rankQuery.result = null
  scoreQuery.loading = false
  rankQuery.loading = false
  try {
    await loadOptions(seq)
  } catch {
    if (seq === scopeSeq) loading.value = false
    return
  }
  if (seq !== scopeSeq) return
  if (!query.category) {
    loading.value = false
    return
  }
  scopeReady.value = true
  const tasks = [loadControlLines(), loadTable()]
  if (scoreQuery.score !== null && scoreQuery.score !== undefined) {
    tasks.push(doScoreToRank())
  }
  if (rankQuery.rank !== null && rankQuery.rank !== undefined) {
    tasks.push(doRankToScore())
  }
  await Promise.allSettled(tasks)
}

function onScopeChange() {
  refreshAll()
}

function onSizeChange() {
  page.value = 1
  loadTable()
}

async function doScoreToRank() {
  if (!scopeReady.value) return
  if (scoreQuery.score === null || scoreQuery.score === undefined) {
    ElMessage.warning('请输入分数')
    return
  }
  const seq = ++scoreSeq
  const request = { ...query, score: scoreQuery.score }
  scoreQuery.loading = true
  scoreQuery.result = null
  try {
    const data = await getScoreToRank(request)
    if (seq === scoreSeq) {
      scoreQuery.result = data
    }
  } catch (e) {
    if (seq === scoreSeq) {
      scoreQuery.result = null
    }
  } finally {
    if (seq === scoreSeq) {
      scoreQuery.loading = false
    }
  }
}

async function doRankToScore() {
  if (!scopeReady.value) return
  if (!rankQuery.rank || rankQuery.rank < 1) {
    ElMessage.warning('请输入位次')
    return
  }
  const seq = ++rankSeq
  const request = { ...query, rank: rankQuery.rank }
  rankQuery.loading = true
  rankQuery.result = null
  try {
    const data = await getRankToScore(request)
    if (seq === rankSeq) {
      rankQuery.result = data
    }
  } catch (e) {
    if (seq === rankSeq) {
      rankQuery.result = null
    }
  } finally {
    if (seq === rankSeq) {
      rankQuery.loading = false
    }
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
  margin-top: 4px;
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
.convert-card :deep(.el-card__body) {
  min-height: 190px;
}
.convert-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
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
