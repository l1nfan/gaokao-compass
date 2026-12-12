<template>
  <div>
    <el-card class="filter-card">
      <template #header>
        <div class="card-title">专业查询 <span class="sub">（模块4 · 专业目录聚合检索）</span></div>
      </template>
      <el-form :model="query" inline label-width="70px" @submit.prevent>
        <el-form-item label="关键字">
          <el-input v-model="query.keyword" clearable placeholder="专业名称" style="width: 180px"
                    @keyup.enter="onSearch" />
        </el-form-item>
        <el-form-item label="考生省份">
          <el-select v-model="query.province" clearable placeholder="全国" style="width: 130px"
                     @change="onScopeChange">
            <el-option v-for="o in filters.provinces" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="年份">
          <el-select v-model="query.examYear" clearable placeholder="全部" style="width: 110px"
                     @change="onScopeChange">
            <el-option v-for="o in filters.years" :key="o.value" :label="o.value + ' 年'" :value="Number(o.value)" />
          </el-select>
        </el-form-item>
        <el-form-item label="科类">
          <el-select v-model="query.category" clearable placeholder="全部" style="width: 120px">
            <el-option v-for="o in filters.categories" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="批次">
          <el-select v-model="query.batch" clearable placeholder="全部" style="width: 120px">
            <el-option v-for="o in filters.batches" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="选科要求">
          <el-select v-model="query.subjectRequirement" clearable placeholder="全部" style="width: 190px">
            <el-option v-for="o in filters.subjectRequirements" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="排序">
          <el-select v-model="query.sortBy" style="width: 140px">
            <el-option label="开设院校数" value="schoolCount" />
            <el-option label="招生计划数" value="planTotal" />
            <el-option label="专业名称" value="majorName" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="onSearch">查询</el-button>
          <el-button @click="onReset">重置</el-button>
        </el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" show-icon class="tip"
                title="招生计划数为当前筛选口径（省份/年份/科类/批次）下的累计值；不选省份时为全国累计。" />
    </el-card>

    <el-card class="table-card">
      <el-table :data="records" v-loading="loading" border stripe>
        <el-table-column label="专业名称" min-width="220">
          <template #default="{ row }">
            <el-link type="primary" @click="goDetail(row)">{{ row.majorName }}</el-link>
          </template>
        </el-table-column>
        <el-table-column prop="schoolCount" label="开设院校数" width="110" />
        <el-table-column label="招生计划数" width="120">
          <template #default="{ row }">{{ formatNumber(row.planTotal) }}</template>
        </el-table-column>
        <el-table-column label="平均学费（元/年）" width="150">
          <template #default="{ row }">{{ formatNumber(row.avgTuition) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="goDetail(row)">招生明细</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <SearchPagination v-model:current-page="query.page" v-model:page-size="query.size" :total="total"
                       :page-sizes="[10, 20, 50, 100]"
                       @current-change="load" @size-change="onSearch" />
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { defaultYear } from '../composables/useExamScope'
import SearchPagination from '../components/SearchPagination.vue'
import { reactive } from 'vue'
import { useScopedSearch } from '../composables/useScopedSearch'
import { useRoute, useRouter } from 'vue-router'
import { getMajorFilters, getMajorPage } from '../api/data'

const router = useRouter()

const initial = useRoute().query
const query = reactive({
  keyword: initial.keyword || '',
  province: initial.province ?? '广东',
  examYear: initial.examYear === '' ? null : Number(initial.examYear) || defaultYear,
  category: initial.category ?? '物理类',
  batch: initial.batch || '',
  subjectRequirement: initial.subjectRequirement || '',
  sortBy: initial.sortBy || 'schoolCount',
  page: Math.max(1, Math.min(200, parseInt(initial.page, 10) || 1)),
  size: [10, 20, 50, 100].includes(Number(initial.size)) ? Number(initial.size) : 20
})

function formatNumber(v) {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  return Number.isNaN(n) ? String(v) : n.toLocaleString('zh-CN')
}

const { filters, records, total, loading, load, onSearch, onScopeChange } =
  useScopedSearch(query, getMajorFilters, () => getMajorPage({
    keyword: query.keyword || undefined,
    province: query.province || undefined,
    examYear: query.examYear || undefined,
    category: query.category || undefined,
    batch: query.batch || undefined,
    subjectRequirement: query.subjectRequirement || undefined,
    sortBy: query.sortBy,
    page: query.page,
    size: query.size
  }))

function onReset() {
  Object.assign(query, {
    keyword: '', province: '广东', examYear: defaultYear, category: '物理类', batch: '',
    subjectRequirement: '', sortBy: 'schoolCount', page: 1, size: 20
  })
  return onScopeChange()
}

function goDetail(row) {
  router.push({ path: '/majors/detail', query: { ...query, name: row.majorName, from: 'majors',
    province: query.province || '', examYear: query.examYear || '', category: query.category || '' } })
}
</script>

<style scoped>
.filter-card {
  margin-bottom: 16px;
}
.card-title {
  font-size: 16px;
  font-weight: 600;
}
.sub {
  color: #909399;
  font-size: 12px;
  font-weight: normal;
  margin-left: 6px;
}
.tip {
  margin-top: 4px;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
