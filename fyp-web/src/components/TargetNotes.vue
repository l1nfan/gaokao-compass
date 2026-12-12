<template>
  <div class="target-notes">
    <div v-if="identity">{{ identity }}</div>
    <div v-if="item.subjectRequirement">选科要求 · {{ item.subjectRequirement }}</div>
    <div v-if="item.majorNote">专业说明 · {{ item.majorNote }}</div>
    <div v-if="item.tuition != null">学费 · {{ item.tuition }} 元/年</div>
    <div v-if="item.historyScope">历史口径 · {{ item.historyScope }}</div>
    <el-tag v-if="item.referenceOnly" type="warning" effect="plain" size="small">无当年计划，仅供参考</el-tag>
    <el-tag v-if="item.eligibility" :type="eligibility.type" effect="plain" size="small">{{ eligibility.text }}</el-tag>
    <div v-if="item.eligibilityNote" class="detail">{{ item.eligibilityNote }}</div>
    <div v-if="item.evaluationReason || item.reason" class="detail">{{ item.evaluationReason || item.reason }}</div>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({ item: { type: Object, required: true } })
const identity = computed(() => {
  const { schoolCode, majorCode, majorGroup, enrollType } = props.item
  return [schoolCode && '院校 ' + schoolCode, majorCode && '专业 ' + majorCode,
    majorGroup && '专业组 ' + majorGroup, enrollType].filter(Boolean).join(' · ')
})
const eligibility = computed(() => {
  if (props.item.eligibility === 'MATCH') return { type: 'success', text: '选科匹配' }
  if (props.item.eligibility === 'MISMATCH') return { type: 'danger', text: '选科不符' }
  return { type: 'warning', text: '资格待核验' }
})
</script>

<style scoped>
.target-notes {
  font-size: 12px;
  line-height: 1.6;
  color: #606266;
  white-space: normal;
  overflow-wrap: anywhere;
}
.el-tag {
  margin: 4px 6px 0 0;
}
.detail {
  color: #935600;
}
</style>
