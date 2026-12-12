import { onMounted, reactive, ref } from 'vue'

/** 录取和专业检索共用的筛选流程。切换省份或年份后先校正条件，再查询列表。 */
export function useScopedSearch(query, fetchFilters, fetchPage) {
  const filters = reactive({ provinces: [], years: [], categories: [], batches: [], subjectRequirements: [] })
  const records = ref([])
  const total = ref(0)
  const loading = ref(false)
  let sequence = 0
  let filtersReady = false

  async function load() {
    const seq = ++sequence
    loading.value = true
    try {
      if (!filtersReady) {
        const options = await fetchFilters({
          province: query.province || undefined,
          examYear: query.examYear || undefined
        })
        if (seq !== sequence) return
        for (const key of Object.keys(filters)) filters[key] = options[key] || []
        for (const [field, choices] of [
          ['category', filters.categories],
          ['batch', filters.batches],
          ['subjectRequirement', filters.subjectRequirements]
        ]) {
          if (query[field] && !choices.some(o => o.value === query[field])) query[field] = ''
        }
        filtersReady = true
      }
      const data = await fetchPage()
      if (seq !== sequence) return
      records.value = data.records || []
      total.value = data.total || 0
    } catch {
      // HTTP 拦截器已显示错误。请求失败后不能继续展示旧条件的结果。
      if (seq !== sequence) return
      records.value = []
      total.value = 0
    } finally {
      if (seq === sequence) loading.value = false
    }
  }

  function onSearch() {
    query.page = 1
    return load()
  }

  function onScopeChange() {
    filtersReady = false
    records.value = []
    total.value = 0
    return onSearch()
  }

  onMounted(load)
  return { filters, records, total, loading, load, onSearch, onScopeChange }
}
