<template>
  <div>
    <el-card class="filter-card">
      <template #header>
        <div class="card-title">录取数据检索 <span class="sub">（模块5 · 多条件组合检索历年录取分数/位次/批次线）</span></div>
      </template>
      <el-form :model="query" inline label-width="76px" @submit.prevent>
        <el-form-item label="考生省份">
          <el-select v-model="query.province" clearable placeholder="全部" style="width: 120px"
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
        <el-form-item label="分数区间">
          <el-input-number v-model="query.minScore" :min="0" :max="scoreLimit" :controls="false"
                           placeholder="最低分" style="width: 90px" />
          <span class="dash">~</span>
          <el-input-number v-model="query.maxScore" :min="0" :max="scoreLimit" :controls="false"
                           placeholder="最高分" style="width: 90px" />
        </el-form-item>
        <el-form-item label="位次区间">
          <el-input-number v-model="query.minRank" :min="1" :controls="false"
                           placeholder="起始位次" style="width: 100px" />
          <span class="dash">~</span>
          <el-input-number v-model="query.maxRank" :min="1" :controls="false"
                           placeholder="结束位次" style="width: 100px" />
        </el-form-item>
        <el-form-item label="院校">
          <el-input v-model="query.schoolKeyword" clearable placeholder="院校名称关键字" style="width: 150px"
                    @keyup.enter="onSearch" />
        </el-form-item>
        <el-form-item label="专业">
          <el-input v-model="query.majorKeyword" clearable placeholder="专业名称关键字" style="width: 150px"
                    @keyup.enter="onSearch" />
        </el-form-item>
        <el-form-item label="标签">
          <el-checkbox v-model="only985">985</el-checkbox>
          <el-checkbox v-model="only211">211</el-checkbox>
        </el-form-item>
        <el-form-item label="排序">
          <el-select v-model="query.sortBy" style="width: 130px">
            <el-option label="分数从高到低" value="scoreDesc" />
            <el-option label="分数从低到高" value="scoreAsc" />
            <el-option label="位次从前到后" value="rankAsc" />
            <el-option label="位次从后到前" value="rankDesc" />
            <el-option label="录取人数从多到少" value="enrollDesc" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="onSearch">查询</el-button>
          <el-button @click="onReset">重置</el-button>
        </el-form-item>
      </el-form>
      <el-alert type="info" :closable="false" show-icon
                title="数据说明：专业粒度录取数据；“批次线/线差”由一分一段表的批次控制线计算得出。" />
    </el-card>

    <el-card>
      <el-table :data="records" v-loading="loading" border stripe>
        <el-table-column prop="examYear" label="年份" width="64" />
        <el-table-column label="院校名称" min-width="150">
          <template #default="{ row }">
            <el-link type="primary" @click="goUniversity(row)">{{ row.schoolName }}</el-link>
            <el-tag v-if="row.is985" size="small" type="danger" class="mini-tag">985</el-tag>
            <el-tag v-if="row.is211" size="small" type="warning" class="mini-tag">211</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="专业名称" min-width="150">
          <template #default="{ row }">
            <el-link type="primary" @click="goMajor(row)">{{ row.majorName }}</el-link>
          </template>
        </el-table-column>
        <el-table-column label="专业组" width="86">
          <template #default="{ row }">{{ display(row.majorGroup, '暂无') }}</template>
        </el-table-column>
        <el-table-column label="批次" width="96">
          <template #default="{ row }">{{ display(row.batch, '暂无') }}</template>
        </el-table-column>
        <el-table-column label="选科要求" min-width="150">
          <template #default="{ row }">{{ display(row.subjectRequirement, '暂无') }}</template>
        </el-table-column>
        <el-table-column label="录取人数" width="86">
          <template #default="{ row }">{{ display(row.enrollCount) }}</template>
        </el-table-column>
        <el-table-column label="最低分" width="78">
          <template #default="{ row }">{{ display(row.minScore) }}</template>
        </el-table-column>
        <el-table-column label="最低位次" width="96">
          <template #default="{ row }">{{ display(row.minRank) }}</template>
        </el-table-column>
        <el-table-column label="批次线" width="78">
          <template #default="{ row }">{{ display(row.controlLine) }}</template>
        </el-table-column>
        <el-table-column label="线差" width="78">
          <template #default="{ row }">
            <span v-if="row.lineDiff !== null && row.lineDiff !== undefined"
                  :class="row.lineDiff >= 0 ? 'diff-up' : 'diff-down'">
              {{ row.lineDiff > 0 ? '+' : '' }}{{ row.lineDiff }}
            </span>
            <span v-else>未公布</span>
          </template>
        </el-table-column>
        <el-table-column label="院校所在地" width="100">
          <template #default="{ row }">{{ display(row.schoolProvince, '暂无') }}</template>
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
import { computed, reactive, ref } from 'vue'
import { useScopedSearch } from '../composables/useScopedSearch'
import { useRouter } from 'vue-router'
import { getScoreFilters, getScorePage } from '../api/data'
import { display } from '../utils/format'
import { maxScoreFor } from '../utils/score'

const router = useRouter()

const query = reactive({
  province: '广东',
  examYear: defaultYear,
  category: '物理类',
  batch: '',
  minScore: null,
  maxScore: null,
  minRank: null,
  maxRank: null,
  schoolKeyword: '',
  majorKeyword: '',
  sortBy: 'scoreDesc',
  page: 1,
  size: 20
})
const scoreLimit = computed(() => query.province ? maxScoreFor(query.province) : 900)
const only985 = ref(false)
const only211 = ref(false)

const { filters, records, total, loading, load, onSearch, onScopeChange } =
  useScopedSearch(query, getScoreFilters, () => getScorePage({
    province: query.province || undefined,
    examYear: query.examYear || undefined,
    category: query.category || undefined,
    batch: query.batch || undefined,
    minScore: query.minScore ?? undefined,
    maxScore: query.maxScore ?? undefined,
    minRank: query.minRank ?? undefined,
    maxRank: query.maxRank ?? undefined,
    schoolKeyword: query.schoolKeyword || undefined,
    majorKeyword: query.majorKeyword || undefined,
    is985: only985.value ? 1 : undefined,
    is211: only211.value ? 1 : undefined,
    sortBy: query.sortBy,
    page: query.page,
    size: query.size
  }))

function onReset() {
  Object.assign(query, {
    province: '广东', examYear: defaultYear, category: '物理类', batch: '',
    minScore: null, maxScore: null, minRank: null, maxRank: null,
    schoolKeyword: '', majorKeyword: '', sortBy: 'scoreDesc', page: 1, size: 20
  })
  only985.value = false
  only211.value = false
  return onScopeChange()
}

function goUniversity(row) {
  router.push({ path: '/universities', query: { keyword: row.schoolName,
    examProvince: row.province || query.province, category: row.category || query.category, examYear: row.examYear } })
}

function goMajor(row) {
  router.push({ path: '/majors/detail', query: { name: row.majorName, schoolName: row.schoolName,
    province: row.province || query.province, category: row.category || query.category,
    examYear: row.examYear, batch: row.batch, subjectRequirement: row.subjectRequirement } })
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
.dash {
  margin: 0 6px;
  color: #909399;
}
.mini-tag {
  margin-left: 4px;
}
.diff-up {
  color: #67c23a;
}
.diff-down {
  color: #f56c6c;
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
