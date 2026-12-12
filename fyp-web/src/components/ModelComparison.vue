<template>
  <section class="experiment">
    <el-card shadow="never">
      <h2>模型对照实验与校准分析</h2>
      <p>根据目标年前三年内至少两年的录取记录预测门槛，再对照目标年公布的专业录取位次。模拟达线率不能解释为个人录取率。</p>
      <el-form label-position="top" class="filters" :disabled="loading" @submit.prevent="run">
        <el-form-item label="考生省份">
          <el-select v-model="query.province" filterable>
            <el-option v-for="p in provinces" :key="p" :value="p" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标年份">
          <el-select v-model="query.examYear">
            <el-option v-for="year in years" :key="year" :value="year" />
          </el-select>
        </el-form-item>
        <el-form-item label="科类">
          <el-select v-model="query.category">
            <el-option v-for="cat in categories" :key="cat" :value="cat" />
          </el-select>
        </el-form-item>
        <el-form-item label="抽样目标数">
          <el-input-number v-model="query.sampleSize" :min="1" :max="500" :precision="0" controls-position="right" />
        </el-form-item>
        <el-form-item label="历史门槛聚合策略">
          <el-select v-model="query.strategy">
            <el-option v-for="(label, key) in strategies" :key="key" :label="label" :value="key" />
          </el-select>
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="loading" :disabled="!query.sampleSize">
          {{ loading ? '回测中' : '运行回测' }}
        </el-button>
      </el-form>
      <el-alert v-if="failure" type="error" :title="failure" :closable="false" show-icon />
      <p v-else-if="!result">最多抽取 500 个目标，每个目标在最近可比年份组内位次中位数的 70% 至 130% 之间模拟 9 个位次。实验不会更改系统参数。</p>
    </el-card>

    <template v-if="result">
      <el-card shadow="never">
        <div class="heading">
          <h3>{{ result.province }} · {{ result.targetYear }} 年 · {{ result.category }}</h3>
          <span v-if="outdated || loading" role="status">上次回测结果 · {{ loading ? '正在重新计算' : '条件已修改，请重新运行回测' }}</span>
          <span>历史范围 {{ result.historyYears }} 年 · {{ strategies[result.aggregationStrategy] }}</span>
        </div>
        <div class="summary">
          <div><span>共同有效样本 / 模拟次数</span><strong>{{ num(common.size) }} / {{ num(result.totalPredictions) }}</strong></div>
          <div><span>有效样本占比</span><strong>{{ percent(common.coverage) }}</strong></div>
          <div><span>有效目标 / 抽样目标</span><strong>{{ num(common.targets) }} / {{ num(result.sampledTargets) }}</strong></div>
          <div><span>有效样本覆盖院校</span><strong>{{ num(common.schools) }} 所</strong></div>
          <div><span>模拟达线次数</span><strong>{{ num(common.positives) }}</strong></div>
        </div>
        <p>共 {{ num(result.totalTargetsWithHistory) }} 个可比目标。一分一段最大可用位次 {{ num(common.maxRank) }}。
          以下按顺序排除 {{ num(result.totalPredictions - common.size) }} 次模拟，每次只计一个原因。</p>
        <ul class="excluded">
          <li v-for="(label, key) in reasons" :key="key">{{ label }} <b>{{ num(common.excluded[key]) }}</b></li>
        </ul>
        <el-alert v-if="common.warnings?.length" type="warning" :title="common.warnings.join(' ')" :closable="false" show-icon />
        <details>
          <summary>数据版本与抽样依据</summary>
          <p>目标按院校专业分组排序后等距抽样。各策略均以最近可比年份的组内中位位次为基准，模拟倍数为 {{ result.config.ratios.join('、') }}。同一目标内的各次模拟并不独立。</p>
          <p>计划覆盖 {{ coverageLabel }} · 同年专业方向对齐 {{ result.alignedDirectionRows }} 条 · 抽样前忽略无效门槛位次 {{ result.invalidActualRows }} 条</p>
          <p>模型版本 {{ result.modelVersion }} · 数据版本 {{ result.dataVersion }} · 共同样本指纹 {{ common.sampleId || '—' }}</p>
        </details>
      </el-card>

      <template v-if="common.size">
        <el-card shadow="never">
          <h3>共同样本上的模型表现</h3>
          <p>各模型使用相同的目标、模拟位次和达线标签。综合模型与固定权重均按位次法 / 线差法的顺序显示权重。</p>
          <div class="scroll">
            <table aria-label="模型对照结果">
              <thead>
                <tr><th>模型</th><th>样本数</th><th>准确率</th><th>精确率</th><th>召回率</th><th>F1</th><th>AUC</th><th>Brier ↓</th><th>ECE ↓</th></tr>
              </thead>
              <tbody>
                <tr v-for="model in models" :key="model.key" :class="{ focus: model.key === 'combined' }">
                  <th scope="row">{{ model.name }}</th>
                  <td>{{ num(model.size) }}</td>
                  <td>{{ percent(model.accuracy) }}</td><td>{{ percent(model.precision) }}</td>
                  <td>{{ percent(model.recall) }}</td><td>{{ decimal(model.f1) }}</td>
                  <td>{{ decimal(model.auc) }}</td><td>{{ decimal(model.brier) }}</td><td>{{ decimal(model.ece) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p>预测概率达到 {{ percent(result.config.decisionThreshold) }} 判作达线。基线直接按最近可比年份的组内位次中位数判断达线与否，属于硬分类，其中 {{ common.olderBaselineTargets }} 个目标使用更早年份的记录。横线表示指标不适用或无法计算。</p>
          <p>Brier 为预测概率与达线标签（0 或 1）的均方误差。ECE 为各概率箱内平均预测与模拟达线率之差的绝对值，按样本数加权平均。两者越小越好。固定权重仅用于敏感性分析。</p>
        </el-card>
        <el-card shadow="never">
          <div class="heading">
            <h3>概率校准</h3>
            <el-select v-model="selected" aria-label="校准模型" style="width: 205px">
              <el-option v-for="model in models.filter(m => !m.hardClassifier)" :key="model.key"
                         :label="model.name" :value="model.key" />
            </el-select>
          </div>
          <CalibrationChart :rows="active.calibration" :count="result.config.calibrationBins"
                            :minimum="result.config.smallSampleThreshold" />
          <h4>冲稳保分档</h4>
          <div class="levels">
            <div v-for="bucket in active.buckets" :key="bucket.bucket">
              <b>{{ bucket.bucket }}</b> · {{ num(bucket.count) }} 次 · 达线 {{ percent(bucket.cutoffPassRate) }}
              <p>平均预测 {{ percent(bucket.avgProbability) }}{{ bucket.smallSample ? ' · 样本较少' : '' }}</p>
            </div>
          </div>
          <p>稳档起点 {{ percent(result.config.thresholdWen) }}，保档起点 {{ percent(result.config.thresholdBao) }}。仅显示有样本的分档。</p>
        </el-card>
      </template>
    </template>
  </section>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { runBacktest } from '../api/admin'
import { defaultYear, provinces, useExamScope } from '../composables/useExamScope'
import CalibrationChart from './CalibrationChart.vue'

const query = reactive({ province: '广东', examYear: defaultYear, category: '物理类', sampleSize: 300, strategy: 'DEFAULT' })
const { years, categories } = useExamScope(query)
const strategies = { DEFAULT: '系统配置', EASIEST: '最宽松门槛', MEDIAN: '中位门槛', HARDEST: '最严格门槛' }
const reasons = {
  missingRanking: '无有效一分一段', invalidCutoff: '目标年门槛越界', outOfRange: '模拟位次越界',
  invalidRank: '分段缺失或冲突', missingLine: '缺历史线差或目标年控制线'
}
const num = value => value == null ? '—' : value.toLocaleString('zh-CN')
const percent = value => value == null ? '—' : (value * 100).toFixed(2) + '%'
const decimal = value => value == null ? '—' : value.toFixed(4)
const loading = ref(false)
const failure = ref('')
const result = ref(null)
const outdated = ref(false)
const selected = ref('combined')
const common = computed(() => result.value?.comparison)
const active = computed(() => common.value.metrics[selected.value])
const coverageLabel = computed(() => ({ COMPLETE: '完整', PARTIAL: '部分' })[result.value.planCoverage] || '未核验')
const weights = config => config.weightRank + ' / ' + config.weightLine
const models = computed(() => {
  const names = {
    combined: '综合模型 ' + weights(result.value.config), rank: '位次法', lineDiff: '线差法',
    baselineLastYear: '最近可比年份基线', fixed25: '固定权重', fixed50: '固定权重', fixed75: '固定权重'
  }
  return Object.entries(names).map(([key, name]) => {
    const row = common.value.metrics[key]
    return { key, ...row, name: key.startsWith('fixed') ? name + ' ' + weights(row) : name }
  })
})

watch(categories, values => {
  if (!values.includes(query.category)) query.category = values[0]
})
let sequence = 0
watch(query, () => {
  sequence++
  outdated.value = true
  failure.value = ''
  loading.value = false
}, { flush: 'sync' })

async function run() {
  if (loading.value || !query.sampleSize) return
  const id = ++sequence
  failure.value = ''
  loading.value = true
  try {
    const { province, examYear, category, sampleSize, strategy } = query
    const data = await runBacktest({
      province, category, targetYear: examYear, sampleSize,
      strategy: strategy === 'DEFAULT' ? undefined : strategy
    })
    if (id !== sequence) return
    if (!data?.comparison?.metrics?.combined || !data.config?.ratios) {
      throw new Error('回测结果不完整，请确认推荐服务版本后重试。')
    }
    result.value = data
    outdated.value = false
    selected.value = 'combined'
  } catch (error) {
    if (id !== sequence) return
    result.value = null
    failure.value = error.response?.data?.message || error.message || '回测失败，请稍后重试。'
  } finally {
    if (id === sequence) loading.value = false
  }
}
</script>

<style scoped>
.experiment { display: grid; grid-template-columns: minmax(0, 1fr); gap: 14px; font-size: 14px; font-variant-numeric: tabular-nums; }
h2, h3, h4 { margin: 0; }
h2 { font-size: 18px; }
h3 { font-size: 16px; }
h4 { margin: 20px 0 10px; }
p, .heading span, details { font-size: 13px; line-height: 1.7; color: var(--el-text-color-regular); overflow-wrap: anywhere; }
p { margin: 8px 0; }
p:last-child { margin-bottom: 0; }
.filters { display: flex; flex-wrap: wrap; gap: 12px; align-items: flex-end; margin: 16px 0 8px; }
.filters :deep(.el-form-item) { width: 124px; margin: 0; }
.filters :deep(.el-input-number) { width: 100%; }
.filters :deep(.el-form-item:last-of-type) { width: 154px; }
.heading, .excluded { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.heading { justify-content: space-between; margin-bottom: 12px; }
.summary, .levels { display: grid; grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); gap: 12px; }
.summary span { font-size: 13px; color: #4d647e; }
.summary strong { display: block; font-size: 19px; margin-top: 5px; color: #16568c; }
.levels { grid-template-columns: repeat(auto-fit, minmax(195px, 1fr)); }
.levels div { border-left: 3px solid #a5cbf8; padding: 3px 12px; }
.excluded { list-style: none; padding: 10px 14px; background: #f5f7fb; font-size: 13px; }
details { margin-top: 10px; }
summary { cursor: pointer; color: #176db5; }
.scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; white-space: nowrap; font-size: 13px; }
th, td { padding: 10px; border-bottom: 1px solid var(--el-border-color-lighter); text-align: right; }
th:first-child { text-align: left; }
thead { background: var(--el-fill-color-light); }
.focus { background: #edf6ff; color: #185b9f; }
</style>
