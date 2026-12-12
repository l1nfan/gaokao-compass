<template>
  <el-select v-model="subjects" multiple clearable :multiple-limit="3" placeholder="选择考生科目（最多三门）">
    <el-option v-for="s in options" :key="s" :label="s" :value="s" :disabled="unavailable(s)" />
  </el-select>
</template>

<script setup>
import { computed } from 'vue'

const value = defineModel({ type: String, default: '' })
const props = defineProps({ category: String })
const options = ['物理', '历史', '化学', '生物', '政治', '地理', '技术']
const subjects = computed({
  get: () => (value.value || '').split(/[、+，,／\/＋\s]+/).filter(Boolean),
  set: choices => { value.value = choices.join('+') }
})
function unavailable(subject) {
  const first = { 物理类: '物理', 历史类: '历史' }[props.category]
  if (!first || subjects.value.includes(subject) || subject === first) return false
  return ['物理', '历史'].includes(subject) || subjects.value.filter(s => s !== first).length >= 2
}
</script>
