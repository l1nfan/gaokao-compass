import http from './http'

/** 注册 */
export function register(data) {
  return http.post('/user/auth/register', data)
}

/** 登录 */
export function login(data) {
  return http.post('/user/auth/login', data)
}

/** 登出 */
export function logout() {
  return http.post('/user/auth/logout')
}

/** 当前登录用户 */
export function getMe() {
  return http.get('/user/auth/me')
}

/** 更新当前用户的展示名 */
export function changeUsername(username) {
  return http.post('/user/auth/change-username', { username })
}

/** 发送邮箱验证码：scene = REGISTER / RESET */
export function sendEmailCode(email, scene) {
  return http.post('/user/auth/email-code', { email, scene })
}

/** 重置密码 */
export function resetPassword(data) {
  return http.post('/user/auth/reset-password', data)
}

/** 登录后修改密码 */
export function changePassword(data) {
  return http.post('/user/auth/change-password', data)
}

/** 考生档案 */
export function getMyProfile() {
  return http.get('/user/profile')
}

export function updateMyProfile(data) {
  return http.put('/user/profile', data)
}

/** 考生邀请码 */
export function getInviteCode() {
  return http.get('/user/parent/invite-code')
}

/** 考生重新生成邀请码（旧码立即失效） */
export function refreshInviteCode() {
  return http.post('/user/parent/invite-code/refresh')
}

/** 家长：绑定考生 */
export function bindStudent(data) {
  return http.post('/user/parent/bind', data)
}

/** 家长：已绑定考生列表 */
export function listMyStudents() {
  return http.get('/user/parent/students')
}

/** 家长：解绑 */
export function unbindStudent(studentUserId) {
  return http.delete(`/user/parent/students/${studentUserId}`)
}

export function listMyParents() {
  return http.get('/user/parent/parents')
}

export function revokeParent(parentUserId) {
  return http.delete(`/user/parent/parents/${parentUserId}`)
}
