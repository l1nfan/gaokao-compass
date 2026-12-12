<template>
  <div>
    <el-card class="header-card">
      <div class="header">
        <div>
          <el-button link type="primary" @click="back">← 返回</el-button>
          <span class="major-name">{{ majorName }}</span>
          <span class="summary">共 {{ total }} 条招生计划</span>
        </div>
        <div class="filters">
          <el-select v-model="query.province" @change="onScopeChange" clearable placeholder="考生省份" style="width: 120px">
            <el-option v-for="o in filters.provinces" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
          <el-select v-model="query.examYear" @change="onScopeChange" clearable placeholder="年份（全部）" style="width: 120px">
            <el-option v-for="o in filters.years" :key="o.value" :label="o.value + ' 年'" :value="Number(o.value)" />
          </el-select>
          <el-select v-model="query.category" clearable placeholder="科类（全部）" style="width: 130px">
            <el-option v-for="o in filters.categories" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
          <el-select v-model="query.batch" clearable placeholder="批次（全部）" style="width: 130px">
            <el-option v-for="o in filters.batches" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
          <el-select v-model="query.subjectRequirement" clearable placeholder="选科要求（全部）" style="width: 195px">
            <el-option v-for="o in filters.subjectRequirements" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
          <el-input v-model="query.schoolName" clearable placeholder="院校全称（可选）" style="width: 180px"
                    @keyup.enter="onSearch" />
          <el-button type="primary" @click="onSearch">查询</el-button>
        </div>
      </div>
      <el-alert v-if="query.examYear && filters.years.length && !filters.years.some(y => Number(y.value) === query.examYear)"
                type="warning" :closable="false" show-icon :title="query.examYear + ' 年暂无招生计划，请切换参考年份。'" />
      <el-alert type="info" :closable="false" show-icon
                title="数据说明：招生明细按“院校 × 专业组 × 批次 × 科类 × 招生类型 × 年份 × 考生省份”统计，招生人数为计划数。" />
    </el-card>

    <el-card>
      <el-table :data="records" v-loading="loading" border stripe>
        <el-table-column label="院校名称" min-width="190">
          <template #default="{ row }">
            <el-link type="primary" @click="goUniversity(row.schoolName)">{{ row.schoolName }}</el-link>
          </template>
        </el-table-column>
        <el-table-column prop="examYear" label="年份" width="70" />
        <el-table-column prop="province" label="考生省份" width="90" />
        <el-table-column prop="batch" label="批次" width="110" />
        <el-table-column prop="enrollType" label="招生类型" width="100" />
        <el-table-column prop="majorGroup" label="专业组" width="90" />
        <el-table-column prop="majorCode" label="专业代码" width="90" />
        <el-table-column prop="subjectRequirement" label="选科要求" min-width="160" />
        <el-table-column prop="majorNote" label="专业说明" min-width="180" />
        <el-table-column prop="planCount" label="招生人数" width="90" />
        <el-table-column prop="durationYears" label="学制" width="70" />
        <el-table-column label="学费（元/年）" width="110">
          <template #default="{ row }">{{ row.tuition ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="category" label="科类" width="80" />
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
import SearchPagination from '../components/SearchPagination.vue'
import { reactive } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getMajorPlans, getMajorFilters } from '../api/data'
import { useScopedSearch } from '../composables/useScopedSearch'

const route = useRoute()
const router = useRouter()
const initial = route.query
const majorName = String(initial.name || '')
if (!majorName) router.replace('/majors')
const query = reactive({
  province: initial.province || '', examYear: Number(initial.examYear) || null,
  category: initial.category || '', batch: initial.batch || '',
  subjectRequirement: initial.subjectRequirement || '', schoolName: initial.schoolName || '',
  page: 1, size: 20
})

const { filters, records, total, loading, load, onSearch, onScopeChange } =
  useScopedSearch(query, getMajorFilters, () => majorName ? getMajorPlans({
    majorName,
    province: query.province || undefined,
    examYear: query.examYear || undefined,
    category: query.category || undefined,
    batch: query.batch || undefined,
    subjectRequirement: query.subjectRequirement || undefined,
    schoolName: query.schoolName || undefined,
    page: query.page,
    size: query.size
  }) : {})

function goUniversity(name) {
  router.push({ path: '/universities', query: {
    keyword: name, examProvince: query.province, examYear: query.examYear, category: query.category
  } })
}

function back() {
  if (initial.from === 'majors') {
    const { name, from, ...filters } = initial
    router.replace({ path: '/majors', query: filters })
  } else if (window.history.state?.back) {
    router.back()
  } else {
    router.replace('/majors')
  }
}
</script>

<style scoped>
.header-card {
  margin-bottom: 16px;
}
.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}
.major-name {
  font-size: 20px;
  font-weight: 600;
  margin: 0 10px 0 8px;
}
.summary {
  color: #909399;
  font-size: 13px;
}
.filters {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
