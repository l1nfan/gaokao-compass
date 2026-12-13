// 只携带招生目标本身，概率和资格由方案服务按目标方案重算。
export function targetFields(row = {}) {
  return Object.fromEntries(['schoolName', 'schoolCode', 'majorName', 'majorCode', 'majorGroup',
    'batch', 'enrollType', 'subjectRequirement', 'majorNote'].map(key => [key, row[key] ?? '']))
}

export function recommendationContext(candidate) {
  const { province, category, examYear, score, rank, studentUserId, subjectChoice } = candidate
  return { province, category, examYear, score: score ?? null, rankNo: rank ?? null,
    studentUserId: studentUserId ?? null, subjectChoice: subjectChoice || '' }
}

export function planMatches(plan, candidate) {
  if (!plan || !candidate || plan.status !== 'DRAFT') return false
  const { subjectChoice, ...context } = recommendationContext(candidate)
  return normalizedSubjects(plan.subjectChoice) === normalizedSubjects(subjectChoice)
    && Object.entries(context).every(([key, value]) => (plan[key] ?? '') === (value ?? ''))
}

function normalizedSubjects(value) {
  return [...new Set((value || '').match(/物理|历史|化学|生物|地理|政治|技术/g))].sort().join('+')
}

export function bucketType(bucket) {
  return ({ 冲: 'danger', 稳: 'warning', 保: 'success' })[bucket] || 'info'
}

export function eligibilityTag(item = {}) {
  if (item.eligibility === 'MATCH') return { type: 'success', text: '选科匹配' }
  if (item.eligibility === 'MISMATCH') return { type: 'danger', text: '选科不符' }
  return { type: 'warning', text: '资格待核验' }
}

// 分档按未取整值判定。四舍五入跨过分界线时直接标注所在一侧，避免把“冲”显示成已经达到稳档。
export function bucketPercent(percent, bucket, thresholds) {
  if (percent == null) return '—'
  const upper = bucket === '冲' ? thresholds?.thresholdWen : bucket === '稳' ? thresholds?.thresholdBao : null
  const lower = bucket === '保' ? thresholds?.thresholdBao : bucket === '稳' ? thresholds?.thresholdWen : null
  const boundary = value => Number((value * 100).toFixed(6))
  if (upper != null && percent >= boundary(upper)) return '<' + boundary(upper) + '%'
  if (lower != null && percent < boundary(lower)) return '≥' + boundary(lower) + '%'
  return percent + '%'
}

export function bucketColor(bucket) {
  return ({ 冲: '#f56c6c', 稳: '#e6a23c', 保: '#67c23a' })[bucket] || '#909399'
}

export function riskTagType(level = '') {
  if (level?.includes('高') || level === '选科冲突') return 'danger'
  if (['资格待核验', '评估不完整'].includes(level) || level?.includes('偏') || level?.includes('不足')) return 'warning'
  if (level?.includes('均衡')) return 'success'
  return 'info'
}

export function averageText(probabilities) {
  if (probabilities?.average == null || probabilities.evaluated === 0) return '待评估'
  return (probabilities.average * 100).toFixed(1) + '%'
}

export function coverageText(probabilities) {
  if (probabilities?.coveragePercent == null) return '—'
  const { coveragePercent, evaluated, unevaluated } = probabilities
  return coveragePercent + '%' + (evaluated != null && unevaluated != null
    ? `（已评 ${evaluated}，待评 ${unevaluated}）` : '')
}

export function orderText(plan) {
  if (plan.orderOk == null || plan.probabilities?.evaluated === 0) return '待评估'
  return plan.orderOk ? '已评志愿符合冲→稳→保梯度' : '已评志愿未按冲→稳→保排列'
}
