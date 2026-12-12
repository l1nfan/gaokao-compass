<template>
  <div class="calibration">
    <figure>
      <svg viewBox="0 0 330 310" role="img" aria-label="校准图，横轴为平均预测概率，纵轴为模拟达线率">
        <text x="44" y="15">模拟达线率</text>
        <g v-for="tick in ticks" :key="tick">
          <path :d="`M44 ${y(tick)} H284 M${x(tick)} 30 V270`" class="grid" />
          <text x="36" :y="y(tick)+4" text-anchor="end">{{ tick * 100 }}%</text>
          <text :x="x(tick)" y="286" text-anchor="middle">{{ tick * 100 }}%</text>
        </g>
        <text x="164" y="306" text-anchor="middle">平均预测概率</text>
        <path d="M44 270 L284 30" class="ideal" />
        <g v-for="bin in rows" :key="bin.index" :class="['point', { small: bin.smallSample }]">
          <line :x1="x(bin.avgProbability)" :x2="x(bin.avgProbability)"
                :y1="y(bin.avgProbability)" :y2="y(bin.cutoffPassRate)" />
          <circle :cx="x(bin.avgProbability)" :cy="y(bin.cutoffPassRate)" r="5">
            <title>{{ range(bin.index) }} · {{ bin.count }} 次 · 预测 {{ percent(bin.avgProbability) }} · 达线 {{ percent(bin.cutoffPassRate) }}</title>
          </circle>
        </g>
      </svg>
      <figcaption>虚线为理想校准。点在虚线下方表示预测偏高，上方表示偏低。</figcaption>
    </figure>
    <div class="bin-table">
      <table aria-label="概率校准分箱">
        <thead>
          <tr><th>概率区间</th><th>样本数</th><th>平均预测</th><th>模拟达线率</th><th>偏差（百分点）</th></tr>
        </thead>
        <tbody>
          <tr v-for="(bin, index) in bins" :key="index" :class="{ empty: !bin }">
            <th scope="row">{{ range(index) }}</th>
            <td :class="{ caution: bin?.smallSample }">{{ bin?.count ?? 0 }}{{ bin?.smallSample ? ' *' : '' }}</td>
            <td>{{ percent(bin?.avgProbability) }}</td>
            <td>{{ percent(bin?.cutoffPassRate) }}</td>
            <td>{{ gap(bin?.gap) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
  <p>每箱含左端点，最后一箱含 100%。橙色点和 * 表示该箱不足 {{ minimum }} 次，空箱不绘点。偏差为平均预测减模拟达线率。</p>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  rows: { type: Array, required: true },
  count: { type: Number, required: true },
  minimum: { type: Number, required: true }
})
const ticks = [0, 0.25, 0.5, 0.75, 1]
const x = value => 44 + value * 240
const y = value => 270 - value * 240
const bins = computed(() => Array.from({ length: props.count }, (_, i) => props.rows.find(bin => bin.index === i)))
const range = i => `${100 * i / props.count}%–${100 * (i + 1) / props.count}%`
const percent = value => value == null ? '—' : (value * 100).toFixed(2) + '%'
const gap = value => value == null ? '—' : (value > 0 ? '+' : '') + (value * 100).toFixed(2)
</script>

<style scoped>
.calibration {
  display: grid;
  grid-template-columns: minmax(270px, 35%) minmax(0, 1fr);
  gap: 16px;
  align-items: center;
}
figure { margin: 0; text-align: center; }
svg { width: min(100%, 355px); font-size: 12px; fill: #465972; }
.grid { fill: none; stroke: #e4eaf2; }
.ideal { stroke: #78899d; stroke-width: 1.5; stroke-dasharray: 5,4; }
.point { color: #196aca; }
.small { color: #ba610a; }
circle { fill: currentColor; stroke: white; stroke-width: 1.5; }
line { stroke: currentColor; opacity: .55; stroke-width: 1.5; }
.bin-table { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; white-space: nowrap; }
th, td { padding: 8px 6px; border-bottom: 1px solid var(--el-border-color-lighter); text-align: right; }
th:first-child { text-align: left; font-weight: 500; }
thead { background: var(--el-fill-color-light); }
.empty { color: var(--el-text-color-secondary); }
.caution { color: #a95203; }
figcaption, p { margin: 8px 0; font-size: 12px; line-height: 1.65; color: var(--el-text-color-regular); }
@media (max-width: 1050px) {
  .calibration { grid-template-columns: minmax(0, 1fr); }
}
</style>
