<template>
  <div ref="host" class="rank-chart" role="img" :aria-label="description"></div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { init, use } from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([LineChart, GridComponent, TooltipComponent, CanvasRenderer])

const props = defineProps({
  history: { type: Array, required: true },
  examYear: Number,
  rank: Number
})
const host = ref()
let chart
let observer

// 缺少可比记录的年份留空，避免把不连续的两年画成连续的变化趋势。
const series = computed(() => {
  const byYear = new Map(props.history.map(row => [row.examYear, row.minRank]))
  const years = props.examYear ? [props.examYear - 3, props.examYear - 2, props.examYear - 1] : [...byYear.keys()]
  return years.map(year => ({ year, rank: byYear.get(year) ?? null }))
})
const description = computed(() => {
  const trend = series.value.map(point => point.year + ' 年' +
    (point.rank == null ? '无可比记录' : '最低位次 ' + point.rank)).join('，')
  return props.rank == null ? trend : trend + '。考生位次 ' + props.rank
})

function draw() {
  const rows = series.value
  chart?.setOption({
    animation: false,
    grid: { top: 18, left: 10, right: 12, bottom: 4, containLabel: true },
    tooltip: { trigger: 'axis', confine: true, renderMode: 'richText', valueFormatter: n => n == null ? '无可比记录' : n.toLocaleString('zh-CN') + ' 位' },
    xAxis: {
      type: 'category', data: rows.map(row => row.year + ' 年'),
      axisLine: { show: false }, axisTick: { show: false }, axisLabel: { color: '#52657a' }
    },
    yAxis: {
      type: 'value', inverse: true, scale: true, splitNumber: 3, minInterval: 1,
      min: ({ min, max }) => Math.max(1, Math.floor(min - Math.max(1, max - min) * 0.15)),
      axisLabel: { color: '#52657a' }, splitLine: { lineStyle: { color: '#e5ebf2' } }
    },
    series: [
      { type: 'line', name: '录取最低位次', data: rows.map(row => row.rank),
        symbol: 'circle', symbolSize: 9, color: '#2569c7', lineStyle: { width: 3 } },
      { type: 'line', name: '考生位次', data: rows.map(() => props.rank ?? null),
        showSymbol: false, color: '#008474', lineStyle: { type: 'dashed' }, z: 1 }
    ]
  }, { notMerge: true })
}

onMounted(() => {
  chart = init(host.value)
  draw()
  observer = new ResizeObserver(() => chart?.resize())
  observer.observe(host.value)
})
watch([series, () => props.rank], draw)
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
  chart = null
})
</script>

<style scoped>
.rank-chart { height: 175px; width: 100%; }
</style>
