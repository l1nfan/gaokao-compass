import { test, expect } from '@playwright/test'

const email = 'candidate@example.com'
const password = 'testpass88'
const code = '012345'
const token = 'test-session'

// 所有接口都在浏览器中拦截，未模拟的请求也不转发给网关。
async function mockApi(page, role = 'STUDENT') {
  const user = { id: 42, role, email, username: 'user_42', profile: null }
  const calls = []
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname.slice(4)
    const ok = data => route.fulfill({ json: { code: 0, data } })
    if (['/data/notice', '/data/university/filters', '/user/profile'].includes(path)) return ok({})
    if (path === '/data/university/page') return ok({ records: [], total: 0 })
    if (path === '/user/admin/users') return ok({ records: [{ ...user, status: 1 }], total: 1 })
    if (path === '/user/admin/users/stats') return ok({ total: 1, admins: 1, students: 0, parents: 0, disabled: 0 })
    if (['/data/admin/configs', '/data/coverage', '/user/parent/parents'].includes(path)) return ok([])
    if (path === '/data/admin/trend') return ok({ years: [], topSchools: [] })
    if (['/data/admin/trend/options', '/data/admin/stats', '/data/admin/import/status'].includes(path)) return ok({})
    const body = req.postDataJSON()
    calls.push([req.method(), path, body])
    if (path === '/user/auth/email-code') return ok({ mock: false })
    if (path === '/user/auth/register') return ok(user)
    if (path === '/user/auth/reset-password') return ok(null)
    if (path === '/user/auth/login') return ok({ token, user })
    if (path === '/user/auth/me') return ok(user)
    if (path === '/user/auth/change-password') return ok(null)
    if (path === '/user/auth/change-username') {
      expect(req.headers().authorization).toBe('Bearer ' + token)
      if (body.username === 'taken') {
        return route.fulfill({ json: { code: 409, message: '用户名已被使用' } })
      }
      return ok({ ...user, username: body.username })
    }
    return route.fulfill({ status: 404, json: { message: path } })
  })
  return { user, calls }
}

const panel = (page, name) => page.getByRole('tabpanel', { name, exact: true })
const input = (form, name) => form.getByLabel(name, { exact: true })
const button = (form, name) => form.getByRole('button', { name, exact: true })

async function checkLoginForm(page) {
  const login = panel(page, '登录')
  await expect(input(login, '邮箱')).toHaveValue(email)
  await expect(input(login, '密码')).toHaveValue('')
  await expect(input(login, '用户名')).toHaveCount(0)
}

test('管理员可以按用户名或邮箱查找用户', async ({ page }) => {
  const { user } = await mockApi(page, 'ADMIN')
  await page.goto('/login')
  const login = panel(page, '登录')
  await input(login, '邮箱').fill(email)
  await input(login, '密码').fill(password)
  await button(login, '登录').click()
  await page.getByRole('tab', { name: '用户管理' }).click()
  const users = panel(page, '用户管理')
  await expect(users.locator('thead th .cell')).toHaveText([
    'ID', '用户名', '角色', '邮箱', '状态', '最后登录', '注册时间', '操作'
  ])
  await expect(users.locator('tbody')).toContainText(user.username)
  await expect(users.locator('tbody')).toContainText(email)
  for (const keyword of [user.username, email]) {
    await users.getByPlaceholder('用户名或邮箱').fill(keyword)
    const request = page.waitForRequest(req => {
      const url = new URL(req.url())
      return url.pathname === '/api/user/admin/users' && url.searchParams.get('keyword') === keyword
    })
    await button(users, '查询').click()
    await request
  }
})

test('用户名不能作为登录凭据', async ({ page }) => {
  const { user, calls } = await mockApi(page)
  await page.goto('/login')
  const login = panel(page, '登录')
  await input(login, '邮箱').fill(user.username)
  await input(login, '密码').fill(password)
  await button(login, '登录').click()
  await expect(page.locator('.el-message--warning')).toContainText('邮箱')
  expect(calls).toEqual([])
})

test('注册不填写用户名，必须验证邮箱，成功后回填登录邮箱', async ({ page }) => {
  const { calls } = await mockApi(page, 'PARENT')
  await page.goto('/login?tab=register')
  const form = panel(page, '注册')
  await expect(input(form, '用户名')).toHaveCount(0)
  await input(form, '邮箱').fill(email)
  await input(form, '密码').fill(password)
  await input(form, '确认密码').fill(password)
  await form.getByText('家长').click()
  await button(form, '注册').click()
  await expect(page.locator('.el-message--warning')).toContainText('验证码')
  expect(calls).toEqual([])
  await button(form, '获取验证码').click()
  await expect(form.getByRole('button', { name: /重发/ })).toBeDisabled()
  await input(form, '验证码').fill(code)
  await button(form, '注册').click()
  await checkLoginForm(page)
  expect(calls).toEqual([
    ['POST', '/user/auth/email-code', { email, scene: 'REGISTER' }],
    ['POST', '/user/auth/register', { email, code, password, role: 'PARENT' }]
  ])
})

test('仅使用邮箱找回密码，成功后回填邮箱并清除旧密码', async ({ page }) => {
  const { calls } = await mockApi(page)
  await page.goto('/login')
  await input(panel(page, '登录'), '密码').fill('oldPass123')
  await page.getByRole('tab', { name: '找回密码' }).click()
  const form = panel(page, '找回密码')
  await expect(form.locator('label')).toHaveText(['邮箱', '验证码', '新密码', '确认密码'])
  await input(form, '邮箱').fill('invalid-email')
  await button(form, '获取验证码').click()
  await expect(page.locator('.el-message--warning')).toContainText('邮箱')
  expect(calls).toEqual([])
  await input(form, '邮箱').fill(email)
  await button(form, '获取验证码').click()
  await expect(form.getByRole('button', { name: /重发/ })).toBeDisabled()
  await input(form, '验证码').fill(code)
  await input(form, '新密码').fill(password)
  await input(form, '确认密码').fill(password)
  await button(form, '重置密码').click()
  await checkLoginForm(page)
  expect(calls).toEqual([
    ['POST', '/user/auth/email-code', { email, scene: 'RESET' }],
    ['POST', '/user/auth/reset-password', { email, code, newPassword: password }]
  ])
})

async function checkSession(page, user) {
  await expect(page.locator('.user-area .username')).toHaveText(user.username)
  if (user.role === 'STUDENT') {
    await expect(page.getByRole('main')).toContainText('用户名 ' + user.username)
  }
  const session = await page.evaluate(() => ({
    token: localStorage.getItem('token'),
    user: JSON.parse(localStorage.getItem('user'))
  }))
  expect(session).toEqual({ token, user })
}

test('恢复旧会话时清除过时字段并保留邮箱、角色和考生档案', async ({ page }) => {
  const { user, calls } = await mockApi(page)
  user.profile = { province: '广东', examYear: 2026 }
  await page.addInitScript(({ token, user }) => {
    localStorage.setItem('token', token)
    localStorage.setItem('user', JSON.stringify({ ...user, legacyContact: 'obsolete' }))
  }, { token, user })
  await page.goto('/student')
  await checkSession(page, user)
  expect(calls).toEqual([])
})

for (const role of ['STUDENT', 'PARENT', 'ADMIN']) {
  test(role + ' 用邮箱登录，重名时保留原用户，改名成功后刷新仍显示新名称', async ({ page }) => {
    const { calls, user } = await mockApi(page, role)
    await page.goto(role === 'STUDENT' ? '/login' : '/login?redirect=/universities')
    const login = panel(page, '登录')
    await input(login, '邮箱').fill(email)
    await input(login, '密码').fill(password)
    await button(login, '登录').click()
    await checkSession(page, user)
    await button(page.locator('.user-area'), '修改用户名').click()
    const dialog = page.getByRole('dialog', { name: '修改用户名' })
    await expect(input(dialog, '新用户名')).toHaveValue(user.username)
    await input(dialog, '新用户名').fill('taken')
    await button(dialog, '确认修改').click()
    await expect(page.getByText('用户名已被使用')).toBeVisible()
    await checkSession(page, user)
    await input(dialog, '新用户名').fill('测试_2026')
    await button(dialog, '确认修改').click()
    await expect(dialog).toBeHidden()
    const updated = { ...user, username: '测试_2026' }
    await checkSession(page, updated)
    await page.reload()
    await checkSession(page, updated)
    expect(calls).toEqual([
      ['POST', '/user/auth/login', { email, password }],
      ['POST', '/user/auth/change-username', { username: 'taken' }],
      ['POST', '/user/auth/change-username', { username: updated.username }]
    ])
  })
}

test('临时密码登录后限制访问，刷新后仍需改密，成功后清空会话', async ({ page }) => {
  const { user, calls } = await mockApi(page)
  user.mustChangePassword = true
  await page.goto('/login')
  const login = panel(page, '登录')
  await input(login, '邮箱').fill(email)
  await input(login, '密码').fill(password)
  await button(login, '登录').click()
  await expect(input(page, '临时密码')).toBeVisible()
  await page.goto('/universities')
  await expect(page).toHaveURL(/\/login$/)
  await input(page, '临时密码').fill(password)
  await input(page, '新密码').fill('newpassword123')
  await input(page, '确认新密码').fill('newpassword123')
  await button(page, '确认修改').click()
  await expect(panel(page, '登录')).toBeVisible()
  expect(await page.evaluate(() => localStorage.getItem('token'))).toBeNull()
  expect(calls.at(-1)).toEqual(['POST', '/user/auth/change-password',
    { oldPassword: password, newPassword: 'newpassword123' }])
})
