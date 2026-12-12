<template>
  <div class="search-pagination">
    <span class="result-total">共 {{ total.toLocaleString('zh-CN') }} 条</span>
    <span class="limit" v-if="total > size * MAX_PAGE">仅展示前 {{ MAX_PAGE }} 页，请缩小筛选范围。</span>
    <el-pagination v-model:current-page="page" v-model:page-size="size" :total="Math.min(total, size * MAX_PAGE)"
                   :page-sizes="pageSizes" layout="sizes, prev, pager, next, jumper"
                   @current-change="emit('current-change')" @size-change="emit('size-change')" />
  </div>
</template>

<script setup>
// 与 gaokao-common PageUtil 的上限一致。显示实际总量，限制翻页和跳页。
const MAX_PAGE = 200
const page = defineModel('currentPage', { type: Number, required: true })
const size = defineModel('pageSize', { type: Number, required: true })
defineProps({ total: { type: Number, required: true }, pageSizes: { type: Array, default: () => [10, 20, 50, 100] } })
const emit = defineEmits(['current-change', 'size-change'])
</script>

<style scoped>
.search-pagination {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  font-size: 14px;
  color: #606266;
  min-width: 0;
}
.el-pagination { max-width: 100%; overflow-x: auto; }
.limit { color: #935600; }
</style>
