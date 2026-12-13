<template>
  <el-table ref="table" :data="items" border stripe class="item-table" :row-key="rowKey"
            @row-click="toggleRow">
    <el-table-column type="expand" width="36">
      <template #default="{ row }">
        <div class="item-detail">
          <div class="detail-grid">
            <div class="detail-item">
              <span class="detail-label">选科要求</span>
              <span>{{ row.subjectRequirement || '—' }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">计划 / 学费</span>
              <span>{{ planText(row) }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">院校代码</span>
              <span>{{ row.schoolCode || '—' }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">专业组</span>
              <span>{{ row.majorGroup || '—' }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">专业代码</span>
              <span>{{ row.majorCode || '—' }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">招生类型</span>
              <span>{{ row.enrollType || '普通类' }}</span>
            </div>
          </div>

          <div v-if="row.majorNote" class="detail-block">
            <span class="detail-label">专业说明</span>
            <p>{{ row.majorNote }}</p>
          </div>

          <div class="detail-grid">
            <div class="detail-item">
              <span class="detail-label">历史依据</span>
              <span>{{ row.historyScope || '—' }}</span>
            </div>
            <div class="detail-item">
              <span class="detail-label">预测门槛</span>
              <span>{{ row.predictedRank != null ? formatRank(row.predictedRank) + ' 位' : '—' }}</span>
            </div>
          </div>

          <div v-if="row.mappedSources?.length" class="detail-block">
            <span class="detail-label">跨年对应</span>
            <p v-for="source in row.mappedSources" :key="source">{{ source }}</p>
          </div>

          <div class="detail-block">
            <span class="detail-label">资格说明</span>
            <p>{{ row.eligibilityNote || '—' }}</p>
          </div>

          <div v-if="row.evaluationReason && row.evaluationReason !== row.eligibilityNote" class="detail-block">
            <span class="detail-label">评估说明</span>
            <p>{{ row.evaluationReason }}</p>
          </div>
        </div>
      </template>
    </el-table-column>

    <el-table-column prop="sortOrder" label="序号" width="56" align="center" />
    <el-table-column label="院校 / 专业" min-width="240">
      <template #default="{ row }">
        <div class="school-name">{{ row.schoolName || '—' }}</div>
        <div class="major-line">
          {{ row.majorName || '—' }}
          <span class="muted"> · {{ row.batch || '—' }}<template v-if="row.majorGroup"> · {{ row.majorGroup }} 组</template></span>
        </div>
      </template>
    </el-table-column>
    <el-table-column label="模型概率" width="170">
      <template #default="{ row }">
        <div v-if="row.probability != null" class="prob-cell">
          <el-progress :percentage="percent(row.probability)" :color="bucketColor(row.bucket)"
                       :show-text="false" :stroke-width="8" />
          <span class="prob-text">{{ percent(row.probability).toFixed(1) }}%</span>
        </div>
        <span v-else class="muted">待评估</span>
      </template>
    </el-table-column>
    <el-table-column label="分档" width="72" align="center">
      <template #default="{ row }">
        <el-tag v-if="row.bucket" size="small" :type="bucketType(row.bucket)">{{ row.bucket }}</el-tag>
        <span v-else class="muted">—</span>
      </template>
    </el-table-column>
    <el-table-column label="资格" width="104" align="center">
      <template #default="{ row }">
        <el-tag size="small" :type="eligibilityTag(row).type" effect="plain">{{ eligibilityTag(row).text }}</el-tag>
      </template>
    </el-table-column>
    <el-table-column label="历史" width="86" align="center">
      <template #default="{ row }">{{ historyYears(row.historyScope) }}</template>
    </el-table-column>
    <el-table-column label="预测门槛" width="96" align="right">
      <template #default="{ row }">{{ row.predictedRank != null ? formatRank(row.predictedRank) : '—' }}</template>
    </el-table-column>
  </el-table>
</template>

<script setup>
import { ref } from 'vue'
import { bucketColor, bucketType, eligibilityTag } from '../utils/plan'

const props = defineProps({ items: { type: Array, default: () => [] } })
const table = ref(null)

const rowKey = (row) => row.id ?? row.sortOrder
const percent = (value) => Math.round(Number(value) * 1000) / 10
const formatRank = (value) => Number(value).toLocaleString('zh-CN')

function planText(row) {
  const plan = row.planCount != null ? '计划 ' + row.planCount + ' 人' : '计划未公布'
  const tuition = row.tuition != null ? '学费 ' + row.tuition + ' 元/年' : '学费未公布'
  return plan + ' · ' + tuition
}

function historyYears(scope) {
  const match = /^(\d+)\s*年/.exec(scope || '')
  return match ? match[1] + ' 年' : '—'
}

function toggleRow(row) {
  table.value?.toggleRowExpansion(row)
}
</script>

<style scoped>
.item-table :deep(.el-table__cell) {
  padding: 8px 0;
}
.item-table :deep(.el-table__row) {
  cursor: pointer;
}
.school-name {
  font-weight: 600;
  line-height: 1.35;
}
.major-line {
  margin-top: 2px;
  line-height: 1.35;
  color: var(--el-text-color-regular);
}
.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.prob-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}
.prob-cell :deep(.el-progress) {
  flex: 1;
}
.prob-text {
  min-width: 44px;
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.item-detail {
  padding: 10px 16px 12px 52px;
  background: var(--el-fill-color-lighter);
}
.detail-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 6px 20px;
}
.detail-item {
  display: flex;
  gap: 10px;
  line-height: 1.5;
  font-size: 13px;
}
.detail-label {
  flex: 0 0 68px;
  color: var(--el-text-color-secondary);
}
.detail-block {
  display: flex;
  gap: 10px;
  margin-top: 6px;
  font-size: 13px;
  line-height: 1.5;
}
.detail-block p {
  margin: 0 0 2px;
  overflow-wrap: anywhere;
}
</style>
