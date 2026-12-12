import http from './http'

/* ===================== 用户管理（模块10，user-service） ===================== */

export function getUserStats() {
  return http.get('/user/admin/users/stats')
}

export function listUsers(params) {
  return http.get('/user/admin/users', { params })
}

export function updateUserStatus(id, status) {
  return http.post(`/user/admin/users/${id}/status`, null, { params: { status } })
}

export function resetUserPassword(id) {
  return http.post(`/user/admin/users/${id}/reset-password`)
}

/* ===================== 数据统计 / 参数配置（模块10，analysis-service） ===================== */

export function getDataStats() {
  return http.get('/data/admin/stats')
}

export function getTrend(params) {
  return http.get('/data/admin/trend', { params })
}

export function getTrendOptions(params) {
  return http.get('/data/admin/trend/options', { params })
}

export function getImportStatus() {
  return http.get('/data/admin/import/status')
}

export function getBatchCoverage(params) {
  return http.get('/data/admin/import/coverage', { params })
}

export function refreshMajorStats() {
  return http.post('/data/admin/refresh-major-stats', null, { timeout: 120000 })
}

export function getConfigs() {
  return http.get('/data/admin/configs')
}

export function updateConfigs(items) {
  return http.put('/data/admin/configs', items)
}

export function runBacktest(params) {
  return http.get('/recommend/evaluate/backtest', { params, timeout: 120000 })
}
