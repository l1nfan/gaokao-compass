<template>
  <el-select v-model="subjects" multiple clearable :multiple-limit="3" placeholder="选择考生科目（最多三门）">
    <el-option v-for="s in options" :key="s" :label="s" :value="s" />
  </el-select>
</template>

<script setup>
import { computed } from 'vue'

const value = defineModel({ type: String, default: '' })
const options = ['物理', '历史', '化学', '生物', '政治', '地理', '技术']
const subjects = computed({
  get: () => (value.value || '').split(/[、+，,／\/＋\s]+/).filter(Boolean),
  set: choices => { value.value = choices.join('+') }
})
</script>
