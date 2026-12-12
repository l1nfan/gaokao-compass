import { computed, onMounted, ref } from 'vue'
import { getCoverage } from '../api/data'

// 无法加载覆盖表时仍允许手填档案，联想采用最近有完整招生计划的参考年。
export const defaultYear = 2025
export const provinces = ['北京', '天津', '河北', '山西', '内蒙古', '辽宁', '吉林', '黑龙江', '上海', '江苏', '浙江',
  '安徽', '福建', '江西', '山东', '河南', '湖北', '湖南', '广东', '广西', '海南', '重庆', '四川', '贵州',
  '云南', '西藏', '陕西', '甘肃', '青海', '宁夏', '新疆']
const defaultCategories = ['物理类', '历史类', '理科', '文科', '综合']
// 与推荐服务 CategoryMapping 的科类别名保持一致。
const categoryAliases = { 物理类: '理科', 历史类: '文科', 理科: '物理类', 文科: '历史类' }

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
  const scopeRows = computed(() => provinceRows.value.filter(row =>
    !form.examYear || Number(row.examYear) === form.examYear))
  const scopeCategories = computed(() => [...new Set(scopeRows.value.map(row => row.category).filter(Boolean))])
  const categories = computed(() => scopeCategories.value.length ? scopeCategories.value : defaultCategories)
  const rankingRows = computed(() => scopeRows.value.filter(row => row.dataset === 'ranking'))
  function rankingsFor(category) {
    return rankingRows.value.filter(row => row.category === category || row.category === categoryAliases[category])
  }
  function preferredCategory(options, previous) {
    // 招生计划还包括艺体类，不能按接口返回顺序替考生选科。
    const regular = defaultCategories.filter(category => options.includes(category))
    return regular.find(category => category === previous || category === categoryAliases[previous])
      || regular.find(category => rankingsFor(category).length) || regular[0] || ''
  }
  const rankingHint = computed(() => {
    // 覆盖信息未加载时交由推荐服务判断。已有实际位次时无需按分数换算。
    if (!coverage.value.length || !form.province || !form.category || !years.value.includes(form.examYear)
        || form.rank != null || form.rankNo != null) return ''
    const rows = rankingsFor(form.category)
    const scope = `${form.province} ${form.examYear} 年${form.category}`
    if (!rows.length) return `${scope}暂无一分一段表，请填写实际位次`
    if (form.score != null && rows.every(row => row.rankingMinScore != null && form.score < row.rankingMinScore)) {
      const minimum = Math.min(...rows.map(row => row.rankingMinScore))
      return `${scope}一分一段表最低收录 ${minimum} 分，${form.score} 分无法换算，请填写实际位次`
    }
    return ''
  })
  const plans = computed(() => provinceRows.value
    .filter(row => row.dataset === 'plan' && (!form.category || row.category === form.category)
      && Number(row.examYear) <= form.examYear)
    .sort((a, b) => b.examYear - a.examYear))
  const planYear = computed(() => Number(plans.value[0]?.examYear)
    || (coverage.value.length ? null : Math.min(form.examYear || defaultYear, defaultYear)))
  // 仅用于推荐页的关键词和条件联想，不决定候选年份和方案所属年份。
  const priorPlanYear = computed(() => {
    if (planYear.value !== form.examYear || plans.value[0]?.status !== 'PARTIAL') return null
    const prior = plans.value.find(row => Number(row.examYear) < form.examYear)
    return prior ? Number(prior.examYear) : null
  })
  const notes = computed(() => {
    const rows = scopeRows.value.filter(row => !form.category || row.category === form.category)
    const messages = []
    if (coverage.value.length && form.province && form.examYear) {
      const score = rows.find(row => row.dataset === 'major_score')
      if (!score) messages.push('该范围暂无专业录取数据')
      else if (score.status === 'PARTIAL') messages.push(score.sourceNote || '专业录取数据仅部分覆盖')
      if (rankingHint.value) messages.push(rankingHint.value)
    }
    if (!planYear.value) messages.push('暂无可参考的招生计划')
    else if (planYear.value !== form.examYear) messages.push('专业联想参考 ' + planYear.value + ' 年招生计划')
    else if (plans.value[0]?.status === 'PARTIAL') messages.push('当年招生计划仅部分收录')
    return messages.join('。')
  })
  return { years, categories, scopeCategories, preferredCategory, rankingHint, planYear, priorPlanYear, notes, loadCoverage }
}
