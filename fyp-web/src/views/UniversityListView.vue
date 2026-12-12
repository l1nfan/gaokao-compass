<template>
  <div>
    <el-card class="filter-card">
      <template #header>
        <div class="card-title">院校查询 <span class="sub">（模块3 · 多维筛选 + 排序 + 分页）</span></div>
      </template>
      <el-form :model="query" inline label-width="70px" @submit.prevent>
        <el-form-item label="关键字">
          <el-input v-model="query.keyword" clearable placeholder="院校名称" style="width: 180px"
                    @keyup.enter="onSearch" />
        </el-form-item>
        <el-form-item label="所在省">
          <el-select v-model="query.province" clearable placeholder="全部" style="width: 130px">
            <el-option v-for="o in filters.provinces" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="query.schoolType" clearable placeholder="全部" style="width: 130px">
            <el-option v-for="o in filters.schoolTypes" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="性质">
          <el-select v-model="query.ownership" clearable placeholder="全部" style="width: 130px">
            <el-option v-for="o in filters.ownerships" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="层次">
          <el-select v-model="query.eduLevel" clearable placeholder="全部" style="width: 130px">
            <el-option v-for="o in filters.eduLevels" :key="o.value" :label="o.value" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="标签">
          <el-checkbox v-model="only985">985</el-checkbox>
          <el-checkbox v-model="only211">211</el-checkbox>
          <el-checkbox v-model="onlyDoubleFirst">双一流</el-checkbox>
        </el-form-item>
        <el-form-item label="排序">
          <el-select v-model="query.sortBy" style="width: 140px">
            <el-option label="综合排名" value="rank" />
            <el-option label="院校名称" value="name" />
            <el-option label="硕士点数量" value="master" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="onSearch">查询</el-button>
          <el-button @click="onReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card class="table-card">
      <el-table :data="records" v-loading="loading" border stripe>
        <el-table-column prop="rankNo" label="排名" width="70" />
        <el-table-column label="院校名称" min-width="200">
          <template #default="{ row }">
            <el-link type="primary" @click="goDetail(row)">{{ row.schoolName }}</el-link>
            <div v-if="row.newSchoolName" class="sub">曾用名：{{ row.newSchoolName }}</div>
          </template>
        </el-table-column>
        <el-table-column label="所在地" width="130">
          <template #default="{ row }">{{ row.province }}{{ row.city ? ' · ' + row.city : '' }}</template>
        </el-table-column>
        <el-table-column prop="schoolType" label="类型" width="90" />
        <el-table-column prop="ownership" label="性质" width="80" />
        <el-table-column prop="eduLevel" label="层次" width="80" />
        <el-table-column label="标签" width="150">
          <template #default="{ row }">
            <el-tag v-if="row.is985" size="small" type="danger">985</el-tag>
            <el-tag v-if="row.is211" size="small" type="warning">211</el-tag>
            <el-tag v-if="row.isDoubleFirst" size="small" type="success">双一流</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="gradRate" label="保研率" width="90" />
        <el-table-column prop="masterPointCount" label="硕士点" width="80" />
        <el-table-column prop="doctorPointCount" label="博士点" width="80" />
        <el-table-column label="操作" width="80" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="goDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <SearchPagination v-model:current-page="query.page" v-model:page-size="query.size" :total="total"
                       :page-sizes="[10, 20, 50, 100]"
                       @current-change="load" @size-change="onSizeChange" />
      </div>
    </el-card>
  </div>
</template>

<script setup>
import SearchPagination from '../components/SearchPagination.vue'
import { reactive, ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getUniversityFilters, getUniversityPage } from '../api/data'

const route = useRoute()
const router = useRouter()

const filters = reactive({ provinces: [], schoolTypes: [], ownerships: [], eduLevels: [] })
const query = reactive({
  keyword: route.query.keyword || '',
  province: '',
  schoolType: '',
  ownership: '',
  eduLevel: '',
  sortBy: 'rank',
  page: 1,
  size: 20
})
const only985 = ref(false)
const only211 = ref(false)
const onlyDoubleFirst = ref(false)

const records = ref([])
const total = ref(0)
const loading = ref(false)

function buildParams() {
  return {
    keyword: query.keyword || undefined,
    province: query.province || undefined,
    schoolType: query.schoolType || undefined,
    ownership: query.ownership || undefined,
    eduLevel: query.eduLevel || undefined,
    is985: only985.value ? 1 : undefined,
    is211: only211.value ? 1 : undefined,
    isDoubleFirst: onlyDoubleFirst.value ? 1 : undefined,
    sortBy: query.sortBy,
    page: query.page,
    size: query.size
  }
}

async function load() {
  loading.value = true
  try {
    const data = await getUniversityPage(buildParams())
    records.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

async function loadFilters() {
  const data = await getUniversityFilters()
  Object.assign(filters, {
    provinces: data.provinces || [],
    schoolTypes: data.schoolTypes || [],
    ownerships: data.ownerships || [],
    eduLevels: data.eduLevels || []
  })
}

function onSearch() {
  query.page = 1
  load()
}

function onReset() {
  Object.assign(query, {
    keyword: '', province: '', schoolType: '', ownership: '', eduLevel: '',
    sortBy: 'rank', page: 1, size: 20
  })
  only985.value = false
  only211.value = false
  onlyDoubleFirst.value = false
  load()
}

function onSizeChange() {
  query.page = 1
  load()
}

function goDetail(row) {
  const { examProvince, category, examYear } = route.query
  router.push({ path: `/universities/${row.id}`, query: { examProvince, category, examYear } })
}

onMounted(async () => {
  await loadFilters()
  await load()
})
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
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
