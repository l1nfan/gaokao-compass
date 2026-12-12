<template>
  <div class="sim-entry">
    <el-button type="primary" plain :disabled="disabled || candidate.score == null" @click="open">
      <el-icon><TrendCharts /></el-icon>分数变化模拟器
    </el-button>
    <small v-if="candidate.score == null">请先补充分数</small>
    <el-dialog v-model="visible" title="分数变化模拟器" width="min(830px, 96vw)"
               top="4vh" append-to-body destroy-on-close @close="cancel">
      <div class="sim-content">
        <div class="context">
          <span>{{ candidate.province }} · {{ candidate.examYear }} 年 · {{ candidate.category }}　基准 {{ candidate.score }} 分</span>
          <el-radio-group v-model="step" size="small" aria-label="分数步长" @change="load">
            <el-radio-button v-for="n in [1, 5, 10]" :key="n" :value="n">每档 {{ n }} 分</el-radio-button>
          </el-radio-group>
        </div>
        <el-skeleton v-if="loading && !current" animated :rows="7" />
        <div v-else-if="error" role="alert" class="notice">
          {{ error }} <el-button link type="primary" @click="load">重试</el-button>
        </div>
        <div v-else-if="current" v-loading="loading" :inert="loading">
          <div class="control">
            <div class="value" aria-live="polite">
              <strong>{{ current.score }} 分</strong>
              <span>{{ signed(current.score - data.baseScore) }}</span>
              <span v-if="current.rank != null">{{ fmt(current.rank) }} 位 · {{ rankChange }}</span>
              <span v-else>缺少对应位次</span>
            </div>
            <div class="slider">
              <el-button circle size="small" :disabled="index <= 0" aria-label="降低模拟分数" @click="index--">−</el-button>
              <el-slider v-model="index" :max="data.points.length - 1" :step="1" show-stops
                         aria-label="模拟分数" :format-tooltip="tooltip" :format-value-text="tooltip" />
              <el-button circle size="small" :disabled="index >= data.points.length - 1" aria-label="提高模拟分数" @click="index++">+</el-button>
            </div>
            <el-button link type="primary" :disabled="index === baseIndex" @click="index = baseIndex">回到基准</el-button>
          </div>
          <div class="counts" v-if="current.rank != null">
            <div v-for="f in fields" :key="f.key" :class="f.key">
              <span>{{ f.name }}</span>
              <b>{{ fmt(current[f.key]) }}</b> 项
              <small>{{ signed(current[f.key] - base[f.key]) }}</small>
            </div>
          </div>
          <p v-else class="notice">当前分数无法换算位次，暂不分档。请选择其他分数。</p>
          <p class="caption">
            统计符合条件的全部 {{ fmt(data.assessedCount) }} 个可评估项目，另有 {{ data.pendingCount }} 项待评估。
            {{ data.referenceOnly ? '暂无当年计划，仅模拟历史门槛。' : data.planCoverage !== 'COMPLETE' ? '当年计划覆盖不完整或尚未核实。' : '' }}
          </p>
          <div class="target">
            <strong>跟踪目标</strong>
            <el-select v-model="target" aria-label="跟踪目标" filterable>
              <el-option v-for="(row, i) in data.targets" :key="i" :label="targetLabel(row)" :value="i" />
            </el-select>
          </div>
          <div class="matrix" aria-label="各分数下的分档与目标变化">
            <div class="table-head">
              <span>分数</span><span>位次</span><span>全部项目 · 冲 / 稳 / 保</span><span>目标达线估计</span>
            </div>
            <button v-for="(p, i) in data.points" :key="p.score" type="button" class="point"
                    :class="{ active: index === i }" :aria-pressed="index === i" @click="index = i">
              <span>{{ p.score }}<small v-if="i === baseIndex"> 基准</small></span>
              <span>{{ fmt(p.rank) }}</span>
              <template v-if="p.rank != null">
                <span class="bar" :aria-label="countsLabel(p)" :title="countsLabel(p)">
                  <i v-for="f in fields" :key="f.key" :class="f.key" :style="{ flex: p[f.key] }"></i>
                </span>
                <span class="estimate" v-if="p.estimates[target]">
                  <b>{{ p.estimates[target].bucket }}</b>
                  {{ bucketPercent(p.estimates[target].probabilityPercent, p.estimates[target].bucket, data.thresholds) }}
                </span>
              </template>
              <span v-else class="gap">暂无一分一段数据</span>
            </button>
          </div>
          <p class="caption">基准分保留本次推荐的位次，其他分数取分段累计位次。跟踪目标来自原推荐列表。达线估计不能代表个人实际录取率。</p>
        </div>
      </div>
      <template #footer>
        <div class="actions">
          <small>应用只更新当前推荐，档案和志愿表保持不变。</small>
          <el-button @click="visible = false">关闭</el-button>
          <el-button type="primary" :disabled="!current?.rank || loading || index === baseIndex" @click="apply">
            应用分数并重新推荐
          </el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import { TrendCharts } from '@element-plus/icons-vue'
import { simulateScores } from '../api/recommend'
import { bucketPercent } from '../utils/plan'

const props = defineProps({ result: { type: Object, required: true }, disabled: Boolean })
const emit = defineEmits(['apply'])
const candidate = computed(() => props.result.candidate)
const fields = [
  { key: 'chong', name: '冲' }, { key: 'wen', name: '稳' }, { key: 'bao', name: '保' }
]
const visible = ref(false)
const loading = ref(false)
const error = ref('')
const step = ref(5)
const data = shallowRef(null)
const index = ref(0)
const target = ref(0)
let sequence = 0
const baseIndex = computed(() => data.value?.points.findIndex(p => p.score === data.value.baseScore) ?? -1)
const base = computed(() => data.value?.points[baseIndex.value])
const current = computed(() => data.value?.points[index.value])
const fmt = n => n == null ? '—' : n.toLocaleString('zh-CN')
const signed = n => n === 0 ? '持平' : (n > 0 ? '+' : '−') + fmt(Math.abs(n))
const tooltip = i => data.value?.points[i]?.score + ' 分'
const rankChange = computed(() => {
  const delta = base.value.rank - current.value.rank
  return delta === 0 ? '位次持平' : (delta > 0 ? '前进 ' : '后退 ') + fmt(Math.abs(delta)) + ' 位'
})
const targetLabel = t => [t.schoolName, t.majorName, t.majorGroup, t.majorCode, t.batch, t.enrollType, t.majorNote].filter(Boolean).join(' · ')
const countsLabel = p => fields.map(f => f.name + ' ' + fmt(p[f.key]) + ' 项').join('，')

function cancel() {
  sequence++
  loading.value = false
}
onBeforeUnmount(cancel)
function open() {
  visible.value = true
  data.value = null
  target.value = 0
  step.value = 5
  load()
}
async function load() {
  const id = ++sequence
  const original = props.result
  loading.value = true
  error.value = ''
  const previous = data.value?.targets[target.value]
  try {
    const response = await simulateScores({ ...original.request, score: candidate.value.score, rank: candidate.value.rank }, step.value)
    if (id !== sequence || original !== props.result) return
    const center = response.points?.find(p => p.score === candidate.value.score)
    if (!center || center.rank !== candidate.value.rank || response.modelVersion !== original.modelVersion ||
        response.dataVersion !== original.dataVersion ||
        (original.matchedCount != null && response.assessedCount + response.pendingCount !== original.matchedCount)) {
      throw new Error('推荐条件或数据已变化，请关闭窗口并重新生成推荐。')
    }
    data.value = response
    index.value = baseIndex.value
    target.value = previous ? Math.max(0, response.targets.findIndex(t => targetLabel(t) === targetLabel(previous))) : 0
  } catch (e) {
    if (id !== sequence) return
    data.value = null
    error.value = e?.message || '暂时无法模拟，请稍后再试。'
  } finally {
    if (id === sequence) loading.value = false
  }
}
function apply() {
  if (loading.value || !current.value?.rank || index.value === baseIndex.value) return
  visible.value = false
  emit('apply', current.value.score)
}
</script>

<style scoped>
.sim-entry, .context, .value, .slider, .actions, .target, .control {
  display: flex;
  align-items: center;
  gap: 12px;
}
.sim-entry .el-icon { margin-right: 6px; }
.sim-content { max-height: 70vh; overflow-y: auto; padding: 0 6px; font-variant-numeric: tabular-nums; }
.context { justify-content: space-between; flex-wrap: wrap; padding-bottom: 12px; }
.control { background: #f1f6fc; border-radius: 8px; padding: 10px 16px; flex-wrap: wrap; }
.value { display: grid; grid-template-columns: auto 1fr; gap: 3px 10px; color: #285496; }
.value strong { font-size: 22px; }
.value span:last-child { grid-column: 1 / -1; font-size: 12px; color: #445976; }
.slider { flex: 1; min-width: 190px; gap: 18px; }
.counts { display: grid; grid-template-columns: repeat(3,1fr); gap: 8px; margin-top: 12px; }
.chong { --accent: #d65a48; }
.wen { --accent: #3479bd; }
.bao { --accent: #12836b; }
.counts > div { border-left: 3px solid var(--accent); padding-left: 10px; font-size: 12px; }
.counts b { font-size: 18px; margin-left: 8px; color: #22354b; }
.counts span { color: var(--accent); font-weight: 600; font-size: 15px; }
.counts small { margin-left: 6px; font-size: 12px; }
.target { margin: 12px 0; }
.target strong { white-space: nowrap; }
.caption, .actions small { font-size: 12px; line-height: 1.6; color: #626f80; }
.notice { padding: 10px; background: #fffaef; color: #835517; }
.point, .table-head {
  display: grid; grid-template-columns: 82px 90px 1fr 114px; gap: 12px; align-items: center;
  padding: 7px 10px; text-align: start; font-size: 13px;
}
.table-head { font-size: 12px; color: #63758a; background: #f6f8fb; }
.point {
  width: 100%; cursor: pointer; background: #fff; color: #33465d;
  border: none; border-bottom: 1px solid #edf1f5; font-variant-numeric: tabular-nums;
}
.point:hover { background: #f6faff; }
.point.active { box-shadow: inset 3px 0 #3479bd; background: #e9f3ff; color: #164d87; font-weight: 600; }
.bar { display: flex; height: 10px; border-radius: 3px; overflow: hidden; }
.bar i { background: var(--accent); }
.gap { grid-column: 3 / -1; }
.estimate b { margin-right: 6px; }
.point small { font-weight: 400; }
.actions { justify-content: flex-end; flex-wrap: wrap; }
.actions small { margin-right: auto; }
.actions .el-button { margin: 0; }
@media (max-width: 570px) {
  .point, .table-head { grid-template-columns: 54px 57px 1fr 72px; padding: 7px 3px; gap: 4px; font-size: 12px; }
  .table-head span:nth-child(3) { font-size: 0; }
  .table-head span:nth-child(3)::after { content: '冲/稳/保'; font-size: 12px; }
  .counts b, .counts small { display: block; margin: 1px 0; }
  .counts b { display: inline-block; margin: 0 2px; font-size: 15px; }
  .counts > div { padding-left: 4px; }
  .control { padding: 8px; }
  .actions small { width: 100%; text-align: left; }
  .slider { min-width: 150px; }
}
</style>
