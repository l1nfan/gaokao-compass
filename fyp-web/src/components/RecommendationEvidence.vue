<template>
  <el-drawer v-model="visible" title="推荐依据" size="min(100vw, 640px)" append-to-body
             destroy-on-close header-class="evidence-heading" body-class="evidence-body">
    <article class="evidence">
      <div class="title">
        <h2>{{ item.schoolName }} · {{ item.majorName }}</h2>
        <el-tag v-if="item.bucket" :type="bucketType(item.bucket)">{{ item.bucket }}档</el-tag>
      </div>
      <p class="muted">{{ context }}</p>
      <p v-if="item.referenceOnly" class="notice">
        未收录当年招生计划，仅按历史门槛模拟。请核实当年是否招生及报考资格。
      </p>
      <p v-else-if="item.planCoverage && item.planCoverage !== 'COMPLETE'" class="notice">
        当年招生计划{{ item.planCoverage === 'PARTIAL' ? '仅部分收录' : '覆盖程度待核实' }}，请以正式招生计划为准。
      </p>

      <template v-if="evidence && item.probabilityPercent != null">
        <div class="summary">
          <div>
            <span>{{ item.referenceOnly ? '历史模拟概率' : '模型概率' }}</span>
            <strong>{{ bucketPercent(item.probabilityPercent, item.bucket, evidence) }}</strong>
          </div>
          <div>
            <span>考生 {{ value(candidate.rank, '位') }}</span>
            <b>{{ rankComparison }}</b>
            <span>预测门槛 {{ value(item.predictedRank, '位') }}</span>
          </div>
          <div>
            <span>考生 {{ value(candidate.score, '分') }}</span>
            <b>{{ scoreComparison }}</b>
            <span>预测门槛 {{ value(item.predictedCutoffScore, '分') }}</span>
          </div>
        </div>
        <p class="muted">概率估计达到录取门槛的可能性，不能代表考生的实际录取率。</p>

        <section>
          <div class="title">
            <h3>历年录取最低位次</h3>
            <span class="muted">位次越靠前，图中位置越高</span>
          </div>
          <template v-if="history.length">
            <div class="legend">
              <span>录取最低位次</span>
              <span v-if="candidate.rank != null">考生位次</span>
            </div>
            <AdmissionRankTrend :history="history" :exam-year="candidate.examYear" :rank="candidate.rank" />
            <table aria-label="历年录取明细">
              <thead>
                <tr><th>年份</th><th>批次 / 专业组</th><th>最低位次</th><th>最低分</th><th>控制线</th><th>线差</th></tr>
              </thead>
              <tbody>
                <tr v-for="row in history" :key="row.examYear">
                  <th scope="row">{{ row.examYear }}</th>
                  <td>{{ [row.batch, row.majorGroup].filter(Boolean).join(' / ') || '—' }}</td>
                  <td>{{ value(row.minRank) }}</td>
                  <td>{{ value(row.minScore) }}</td>
                  <td>{{ value(row.controlLine) }}</td>
                  <td>{{ row.lineDiff > 0 ? '+' : '' }}{{ value(row.lineDiff) }}</td>
                </tr>
              </tbody>
            </table>
            <p v-if="history.length < 3" class="muted">仅展示可比记录。缺失年份不插值，不计入模型。</p>
          </template>
          <p v-else class="muted">本次结果未附可比年份的明细。</p>
        </section>

        <section>
          <h3>概率如何计算</h3>
          <p>模型根据历史波动分别估算达标概率，再按本次有效权重加权。</p>
          <div class="weights" aria-hidden="true">
            <span :style="{ flex: evidence.weightRank }"></span>
            <span :style="{ flex: evidence.weightLine }"></span>
          </div>
          <div v-for="method in methods" :key="method.label" class="method">
            <div>
              <b>{{ method.label }}</b>
              <span>{{ method.probability == null ? '未参与计算' : '概率 ' + percent(method.probability) }}</span>
              <span>权重 {{ percent(method.weight) }}</span>
            </div>
            <p class="muted">{{ method.note }}</p>
          </div>
          <p v-if="item.pLine != null" class="muted">
            线差是录取最低分减去同年批次控制线。
            <template v-if="lineBase != null">{{ lineBase }}</template>
          </p>
          <p v-if="fallback" class="notice">
            缺少 {{ candidate.examYear }} 年对应批次控制线，沿用 {{ evidence.controlLineYear }} 年控制线估算。
          </p>
          <p v-if="evidence.thresholdWen != null && evidence.thresholdBao != null" class="muted">
            按未取整的综合概率分档。低于 {{ percent(evidence.thresholdWen) }} 为冲，达到
            {{ percent(evidence.thresholdWen) }} 为稳，达到 {{ percent(evidence.thresholdBao) }} 为保。
          </p>
        </section>
      </template>
      <section v-else class="notice">
        <b>{{ item.probabilityPercent == null ? '待评估' : '缺少计算明细' }}</b>
        <p>{{ item.reason || item.evaluationReason || '本次结果未提供完整的计算依据，请核实招生条件和历史记录。' }}</p>
        <p v-if="item.baseYear != null">
          最近可比记录为 {{ item.baseYear }} 年，最低 {{ value(item.baseMinScore, '分') }}，位次 {{ value(item.baseMinRank) }}。
        </p>
      </section>

      <section>
        <h3>历史匹配与适用范围</h3>
        <p>{{ item.historyScope || '暂无历史匹配说明' }}</p>
        <ul v-if="item.mappedSources?.length" aria-label="跨年对应记录">
          <li v-for="source in item.mappedSources" :key="source">{{ source }}</li>
        </ul>
        <p v-if="strategy" class="muted">同年存在多条可比记录时，{{ strategy }}。</p>
        <p v-if="item.subjectRequirement">选科要求 · {{ item.subjectRequirement }}</p>
        <p v-if="eligibilityNote" :class="{ notice: item.eligibility !== 'MATCH' }">{{ eligibilityNote }}</p>
      </section>
    </article>
  </el-drawer>
</template>

<script setup>
import { computed, defineAsyncComponent, ref, shallowRef } from 'vue'
import { bucketType, bucketPercent } from '../utils/plan'

// 只在打开有可比记录的抽屉时加载 ECharts。
const AdmissionRankTrend = defineAsyncComponent(() => import('./AdmissionRankTrend.vue'))
const visible = ref(false)
const item = shallowRef({})
const candidate = shallowRef({})
function open(target, student) {
  item.value = target
  candidate.value = student
  visible.value = true
}
defineExpose({ open })

const evidence = computed(() => item.value.evidence)
const history = computed(() => evidence.value?.history || [])
const context = computed(() => {
  const { province, category, examYear } = candidate.value
  const { batch, majorGroup, enrollType } = item.value
  return [province, examYear, category, batch, majorGroup && '专业组 ' + majorGroup, enrollType].filter(Boolean).join(' · ')
})
const strategy = computed(() => ({
  EASIEST: '取最低位次数值最大的一条',
  HARDEST: '取最低位次数值最小的一条',
  MEDIAN: '按最低位次排序后取中间记录，偶数条取靠前的一条'
})[evidence.value?.strategy])
const eligibilityNote = computed(() => {
  const target = item.value
  if (target.eligibilityNote) return target.eligibilityNote === target.reason ? '' : target.eligibilityNote
  return ({ MATCH: '选科符合已收录的要求。', UNKNOWN: '报考资格待核验，请查看招生章程。', MISMATCH: '选科与招生要求不符。' })[target.eligibility]
})
const fallback = computed(() => item.value.pLine != null && evidence.value?.controlLineYear != null
  && evidence.value.controlLineYear !== candidate.value.examYear)
const lineBase = computed(() => {
  const source = history.value.find(row => row.examYear === evidence.value.lineSourceYear)
  const cutoff = item.value.predictedCutoffScore
  if (source?.lineDiff == null || cutoff == null) return null
  const gap = source.lineDiff
  return '本次预测门槛分为 ' + value(cutoff - gap) + (gap < 0 ? ' − ' : ' + ') + value(Math.abs(gap)) + ' = ' + value(cutoff, '分') + '。'
})

function value(number, unit = '') {
  return number == null ? '—' : number.toLocaleString('zh-CN', { maximumFractionDigits: 1 }) + (unit ? ' ' + unit : '')
}
function percent(fraction) {
  return fraction == null ? '—' : value(fraction * 100) + '%'
}
function compare(actual, cutoff, unit, ahead, behind) {
  if (actual == null || cutoff == null) return '暂无对比'
  if (actual === cutoff) return '与门槛持平'
  return (actual > cutoff ? ahead : behind) + ' ' + value(Math.abs(actual - cutoff), unit)
}
const rankComparison = computed(() => compare(candidate.value.rank, item.value.predictedRank, '位', '落后', '领先'))
const scoreComparison = computed(() => compare(candidate.value.score, item.value.predictedCutoffScore, '分', '高出', '低于'))
const methods = computed(() => {
  const { pRank, pLine, baseYear } = item.value
  const { weightRank, weightLine, rankSigma, scoreSigma, lineSourceYear, controlLineYear } = evidence.value
  const rankNote = '取最近可比年份' + (baseYear ? '（' + baseYear + '）' : '') + '的最低位次为门槛'
  let scoreNote = candidate.value.score == null ? '缺少考生分数，仅使用位次法。' : '缺少可用的批次控制线或线差，仅使用位次法。'
  if (pLine != null) {
    const line = lineSourceYear ? lineSourceYear + ' 年线差' : '最近可用线差'
    const control = controlLineYear ? controlLineYear + ' 年控制线' : '控制线'
    scoreNote = control + '加上' + line + '得到门槛分' + (scoreSigma == null ? '。' : '，模型标准差为 ' + value(scoreSigma, '分') + '。')
  }
  return [
    { label: '位次法', probability: pRank, weight: weightRank,
      note: rankNote + (rankSigma == null ? '。' : '，模型标准差为 ' + value(rankSigma, '位') + '。') },
    { label: '线差法', probability: pLine, weight: weightLine, note: scoreNote }
  ]
})
</script>

<style scoped>
:global(.el-drawer__header.evidence-heading) {
  margin: 0; padding: 16px 22px; color: #283e58; border-bottom: 1px solid #e5ebf2;
}
:global(.el-drawer__body.evidence-body) { padding: 20px 22px; }
.evidence {
  --rank: #2569c7;
  --line: #008474;
  color: #253b54;
  font: 14px/1.6 system-ui, sans-serif;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.title { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 4px 12px; }
h2, h3, p { margin: 0; }
h2 { font-size: 19px; line-height: 1.4; }
h3 { font-size: 16px; }
p { margin-top: 5px; }
.muted, .legend { color: #556a80; font-size: 13px; }
.notice { background: #fff6e6; color: #884c08; margin-top: 12px; padding: 9px 12px; border-radius: 6px; }
.summary {
  display: grid; grid-template-columns: 1fr 1.3fr 1.2fr; align-items: center;
  margin: 14px 0 8px; padding: 14px 0; background: #f1f6fd; border-radius: 10px;
}
.summary > div { display: grid; gap: 1px; text-align: center; font-size: 12px; color: #53687f; }
.summary > div + div { border-left: 1px solid #d5e1f2; }
.summary strong { color: #1854a5; font-size: 26px; line-height: 1.35; }
.summary b { font-size: 17px; color: #203752; }
section { margin-top: 18px; }
section + section { padding-top: 14px; border-top: 1px solid #e5ebf2; }
.legend { display: flex; gap: 20px; margin-top: 8px; }
.legend span::before {
  display: inline-block; content: ''; width: 21px; margin-right: 6px; vertical-align: middle; border-top: 3px solid var(--rank);
}
.legend span + span::before { border-top: 2px dashed var(--line); }
table { border-collapse: collapse; width: 100%; margin-top: 10px; font-size: 13px; text-align: right; }
thead { background: #f2f5f9; color: #4f6177; }
th, td { padding: 6px; border-bottom: 1px solid #e5ebf2; }
th:first-child, td:nth-child(2), th:nth-child(2) { text-align: left; }
.weights { display: flex; gap: 2px; margin-top: 12px; height: 8px; border-radius: 4px; overflow: hidden; }
.weights span, .method b::before { background: var(--rank); }
.weights span + span, .method + .method b::before { background: var(--line); }
.method { margin: 10px 0; }
.method > div { display: grid; grid-template-columns: 1fr 1fr 1fr; }
.method b::before { content: ''; display: inline-block; width: 9px; height: 9px; border-radius: 50%; margin-right: 6px; }
.method p { margin-top: 0; }
ul { margin: 6px 0; padding-left: 20px; }
@media (max-width: 500px) {
  :global(.el-drawer__body.evidence-body) { padding: 14px; }
  .summary { grid-template-columns: 1fr 1fr; row-gap: 8px; }
  .summary > div:first-child { grid-column: 1 / -1; display: flex; align-items: center; justify-content: center; gap: 8px; }
  .summary > div:nth-child(2) { border: none; }
  .summary b { font-size: 15px; }
  th, td { font-size: 12px; padding: 5px 2px; }
  td { white-space: nowrap; }
  td:nth-child(2) { white-space: normal; }
  .method > div { font-size: 13px; grid-template-columns: 0.9fr 1.2fr 1fr; }
}
</style>
