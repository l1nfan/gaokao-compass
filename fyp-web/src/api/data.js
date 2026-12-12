import http from './http'

/* ===================== 院校查询（模块3） ===================== */

/** 院校分页检索 */
export function getUniversityPage(params) {
  return http.get('/data/university/page', { params })
}

/** 院校详情 */
export function getUniversityDetail(id) {
  return http.get(`/data/university/${id}`)
}

/** 院校历年录取（院校专业组粒度） */
export function getUniversityScores(id, params) {
  return http.get(`/data/university/${id}/scores`, { params })
}

/** 院校各专业录取（专业粒度） */
export function getUniversityMajorScores(id, params) {
  return http.get(`/data/university/${id}/major-scores`, { params })
}

/** 院校筛选器选项 */
export function getUniversityFilters() {
  return http.get('/data/university/filters')
}

/* ===================== 专业查询（模块4） ===================== */

/** 专业聚合分页检索 */
export function getMajorPage(params) {
  return http.get('/data/major/page', { params })
}

/** 某专业在各院校的招生明细 */
export function getMajorPlans(params) {
  return http.get('/data/major/plans', { params })
}

/** 专业检索筛选器选项 */
export function getMajorFilters(params) {
  return http.get('/data/major/filters', { params })
}

/* ===================== 录取数据检索（模块5） ===================== */

/** 录取数据统一检索 */
export function getScorePage(params) {
  return http.get('/data/score/page', { params })
}

/** 录取检索筛选器选项 */
export function getScoreFilters(params) {
  return http.get('/data/score/filters', { params })
}

/* ===================== 一分一段查询（模块5） ===================== */

/** 一分一段表分页 */
export function getRankingPage(params) {
  return http.get('/data/ranking/page', { params })
}

/** 一分一段筛选器选项 */
export function getRankingOptions(params) {
  return http.get('/data/ranking/options', { params })
}

/** 分数 -> 位次 */
export function getScoreToRank(params) {
  return http.get('/data/ranking/score-to-rank', { params })
}

/** 位次 -> 分数 */
export function getRankToScore(params) {
  return http.get('/data/ranking/rank-to-score', { params })
}

/** 批次控制线 */
export function getControlLines(params) {
  return http.get('/data/ranking/control-lines', { params })
}

/* ===================== 公共数据（公告） ===================== */

/** 全站公告（登录用户可读） */
export function getNotice() {
  return http.get('/data/notice')
}


export function getCoverage(params) {
  return http.get('/data/coverage', { params })
}
