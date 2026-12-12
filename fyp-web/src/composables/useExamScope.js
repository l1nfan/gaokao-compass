import { computed, onMounted, ref } from 'vue'
import { getCoverage } from '../api/data'

// 无法加载覆盖表时仍允许手填档案，联想采用最近有完整招生计划的参考年。
export const defaultYear = 2025
export const provinces = ['北京', '天津', '河北', '山西', '内蒙古', '辽宁', '吉林', '黑龙江', '上海', '江苏', '浙江',
  '安徽', '福建', '江西', '山东', '河南', '湖北', '湖南', '广东', '广西', '海南', '重庆', '四川', '贵州',
  '云南', '西藏', '陕西', '甘肃', '青海', '宁夏', '新疆']
const defaultCategories = ['物理类', '历史类', '理科', '文科', '综合']

export function useExamScope(form, auto = true) {
  const coverage = ref([])
  async function loadCoverage() {
    try {
      const rows = await getCoverage()
      coverage.value = Array.isArray(rows) ? rows : []
    } catch {
      coverage.value = []
    }
  }
  if (auto) onMounted(loadCoverage)
  const years = computed(() => {
    const values = [...new Set(coverage.value.map(row => Number(row.examYear)).filter(Boolean))]
    return values.length ? values.sort((a, b) => b - a) : [defaultYear + 1, defaultYear, 2024, 2023, 2022]
  })
  const provinceRows = computed(() => coverage.value.filter(row => row.province === form.province))
  const scopeCategories = computed(() => {
    const rows = provinceRows.value.filter(row => !form.examYear || Number(row.examYear) === form.examYear)
    const choices = [...new Set(rows.map(row => row.category).filter(Boolean))]
    return choices
  })
  const categories = computed(() => scopeCategories.value.length ? scopeCategories.value : defaultCategories)
  const planYear = computed(() => {
    const requested = form.examYear
    const dataYears = provinceRows.value
      .filter(row => row.dataset === 'plan' && (!form.category || row.category === form.category))
      .map(row => Number(row.examYear)).filter(year => year <= requested)
    if (dataYears.length) return Math.max(...dataYears)
    return coverage.value.length ? null : Math.min(requested || defaultYear, defaultYear)
  })
  const notes = computed(() => {
    const rows = provinceRows.value.filter(row => Number(row.examYear) === form.examYear &&
      (!form.category || row.category === form.category))
    const messages = []
    if (coverage.value.length && form.province && form.examYear) {
      const score = rows.find(row => row.dataset === 'major_score')
      if (!score) messages.push('该范围暂无专业录取数据')
      else if (score.status === 'PARTIAL') messages.push(score.sourceNote || '专业录取数据仅部分覆盖')
      if (!rows.some(row => row.dataset === 'ranking')) messages.push('该范围暂无一分一段表，请填写准确位次')
    }
    if (!planYear.value) messages.push('暂无可参考的招生计划')
    else if (planYear.value !== form.examYear) messages.push('专业联想参考 ' + planYear.value + ' 年招生计划')
    return messages.join('。')
  })
  return { years, categories, scopeCategories, planYear, notes, loadCoverage }
}
