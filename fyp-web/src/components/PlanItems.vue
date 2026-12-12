<template>
  <el-table :data="items" border stripe class="item-table">
    <el-table-column prop="sortOrder" label="序号" width="64" />
    <el-table-column prop="schoolName" label="院校名称" min-width="140" />
    <el-table-column prop="majorName" label="专业名称" min-width="140" />
    <el-table-column prop="batch" label="批次" width="100" />
    <el-table-column label="招生计划与报考资格" min-width="230">
      <template #default="{ row }"><TargetNotes :item="row" /></template>
    </el-table-column>
    <el-table-column label="模型概率" width="190">
      <template #default="{ row }">
        <el-progress v-if="row.probability != null" :percentage="Math.round(Number(row.probability) * 1000) / 10"
                     :color="bucketColor(row.bucket)" />
        <span v-else>待评估</span>
      </template>
    </el-table-column>
    <el-table-column label="分档" width="80">
      <template #default="{ row }">
        <el-tag v-if="row.bucket" size="small" :type="bucketType(row.bucket)">{{ row.bucket }}</el-tag>
        <span v-else>—</span>
      </template>
    </el-table-column>
    <el-table-column prop="predictedRank" label="预测门槛位次" width="120" />
  </el-table>
</template>

<script setup>
import TargetNotes from './TargetNotes.vue'
import { bucketColor, bucketType } from '../utils/plan'

defineProps({ items: { type: Array, default: () => [] } })
</script>
