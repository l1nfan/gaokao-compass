import http from './http'

/* ===================== 志愿方案（模块6/7/9） ===================== */

/** 我的方案列表 */
export function listPlans() {
  return http.get('/recommend/plan')
}

/** 方案详情（含志愿项与冲稳保统计） */
export function getPlan(id) {
  return http.get(`/recommend/plan/${id}`)
}

/** 新建方案 */
export function createPlan(data) {
  return http.post('/recommend/plan', data)
}

/** 更新方案 */
export function updatePlan(id, data) {
  return http.put(`/recommend/plan/${id}`, data)
}

/** 删除方案 */
export function deletePlan(id) {
  return http.delete(`/recommend/plan/${id}`)
}

/** 复制方案（含全部志愿项，生成新草稿） */
export function duplicatePlan(id) {
  return http.post(`/recommend/plan/${id}/duplicate`)
}

export function previewPlanOptimization(id, refresh = false) {
  return http.get(`/recommend/plan/${id}/optimization`, { params: refresh ? { refresh } : {}, timeout: 60000 })
}

export function applyPlanOptimization(id, fingerprint) {
  return http.post(`/recommend/plan/${id}/optimization`, { fingerprint }, { timeout: 60000 })
}

/** 方案只读分享信息 */
export function getPlanShare(id) {
  return http.get(`/recommend/plan/${id}/share`)
}

/** 生成/复用方案分享码 */
export function createPlanShare(id) {
  return http.post(`/recommend/plan/${id}/share`)
}

/** 取消方案分享 */
export function revokePlanShare(id) {
  return http.delete(`/recommend/plan/${id}/share`)
}

/** 凭分享码查看只读方案（无需登录） */
export function getSharedPlan(code) {
  return http.get(`/recommend/share/${encodeURIComponent(code)}`)
}

/** 考生确认提交 */
export function submitPlan(id) {
  return http.post(`/recommend/plan/${id}/submit`)
}

/** 添加志愿项 */
export function addPlanItem(id, data) {
  return http.post(`/recommend/plan/${id}/item`, data)
}

/** 修改志愿项 */
export function updatePlanItem(id, itemId, data) {
  return http.put(`/recommend/plan/${id}/item/${itemId}`, data)
}

/** 删除志愿项 */
export function deletePlanItem(id, itemId) {
  return http.delete(`/recommend/plan/${id}/item/${itemId}`)
}

/** 调整志愿顺序 */
export function sortPlanItems(id, itemIds) {
  return http.post(`/recommend/plan/${id}/sort`, { itemIds })
}

/** 重新评估全部志愿 */
export function recomputePlan(id) {
  return http.post(`/recommend/plan/${id}/recompute`)
}

/* ===================== 志愿推荐（模块8） ===================== */

/** 生成冲稳保分层推荐清单 */
export function getRecommendations(data, signal) {
  return http.post('/recommend/recommendation', data, { signal })
}

export function simulateScores(data, step) {
  return http.post('/recommend/simulation', data, { params: { step }, timeout: 30000 })
}

/* ===================== AI 志愿助手（DeepSeek，嵌入推荐页/方案评估页） ===================== */

/** AI 是否已配置（未配置时前端隐藏入口） */
export function getAiStatus() {
  return http.get('/recommend/ai/status')
}

/** 自然语言 → 推荐筛选条件（只解析，不返回录取结果） */
export function parseAiIntent(text, current) {
  return http.post('/recommend/ai/intent', { text, current }, { timeout: 125000 })
}

/** 基于真实推荐结果生成解读 */
export function explainRecommendation(data) {
  return http.post('/recommend/ai/explain', data, { timeout: 125000 })
}

/** 基于真实方案评估生成体检报告（需登录） */
export function auditPlan(planId) {
  return http.post(`/recommend/ai/plan-audit/${planId}`, null, { timeout: 125000 })
}

/* ===================== 方案评估 / 对比 / 导出（模块9） ===================== */

/** 方案整体风险评估 */
export function getPlanAssessment(id) {
  return http.get(`/recommend/plan/${id}/assessment`)
}

/** 多方案横向对比 */
export function comparePlans(ids) {
  return http.get('/recommend/plan/compare', { params: { ids: ids.join(',') } })
}

/** 导出方案志愿表（CSV，Excel 可直接打开） */
export function exportPlanCsv(id) {
  return http.get(`/recommend/plan/${id}/export`, { responseType: 'blob' })
}

/** 导出方案 PDF（后端 PDFBox 生成，含方案信息/风险评估/志愿表） */
export function exportPlanPdf(id) {
  return http.get(`/recommend/plan/${id}/export/pdf`, { responseType: 'blob' })
}

/** 家长：导出考生方案 PDF（只读） */
export function exportStudentPlanPdf(studentUserId, planId) {
  return http.get(`/recommend/plan/student/${studentUserId}/${planId}/export/pdf`, { responseType: 'blob' })
}

/* ===================== 家长只读查看绑定考生方案（模块9） ===================== */

/** 家长：已绑定的考生列表 */
export function listChildren() {
  return http.get('/recommend/plan/children')
}

/** 家长：考生方案列表（只读） */
export function listStudentPlans(studentUserId) {
  return http.get(`/recommend/plan/student/${studentUserId}`)
}

/** 家长：考生方案详情（只读） */
export function getStudentPlanDetail(studentUserId, planId) {
  return http.get(`/recommend/plan/student/${studentUserId}/${planId}`)
}

/** 家长：考生方案评估（只读） */
export function getStudentPlanAssessment(studentUserId, planId) {
  return http.get(`/recommend/plan/student/${studentUserId}/${planId}/assessment`)
}

/** 家长：导出考生方案 CSV（只读） */
export function exportStudentPlanCsv(studentUserId, planId) {
  return http.get(`/recommend/plan/student/${studentUserId}/${planId}/export`, { responseType: 'blob' })
}
