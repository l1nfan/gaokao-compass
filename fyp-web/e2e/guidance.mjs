// 以真实服务和已导入的数据验证四个功能。仅用于专用测试库和没有其他志愿的演示考生。
import assert from 'node:assert/strict'
import { chromium, expect } from '@playwright/test'
import { mkdir } from 'node:fs/promises'
import { join } from 'node:path'

const env = process.env
assert.equal(env.FYP_TEST_DRAFTS, '1', '本测试会创建、删除测试草稿。请先配置专用测试环境，见 docs/FYP-guidance-tests.md')
const origin = new URL(env.FYP_TEST_WEB).origin
assert.ok(/^http:\/\/(localhost|127\.0\.0\.1):\d+$/.test(origin), '请使用本机测试前端')
const errors = []
const browser = await chromium.launch({ channel: env.PLAYWRIGHT_CHANNEL || (process.platform === 'win32' ? 'msedge' : 'chromium') })
let student
const drafts = new Set()

async function api(path, session, method = 'GET', body) {
  const response = await fetch(origin + '/api/' + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(session ? { Authorization: 'Bearer ' + session.token } : {}) },
    body: JSON.stringify(body)
  })
  assert.equal(response.status, 200, path)
  const result = await response.json()
  assert.equal(result.code, 0, path + ' ' + result.message)
  return result.data
}
async function login(role) {
  const email = env['DEMO_' + role + '_EMAIL']
  const password = env['DEMO_' + role + '_PASSWORD']
  assert.ok(email && password, '请配置测试账号 ' + role)
  const session = await api('user/auth/login', null, 'POST', { email, password })
  assert.equal(session.user.role, role)
  return session
}
async function pageFor(session) {
  const page = await browser.newPage({ viewport: { width: 1440, height: 1280 } })
  page.setDefaultTimeout(35000)
  page.on('pageerror', error => errors.push(error.message))
  await page.addInitScript(({ origin, session }) => {
    if (location.origin !== origin) return
    localStorage.setItem('token', session.token)
    localStorage.setItem('user', JSON.stringify(session.user))
  }, { origin, session })
  return page
}
async function capture(locator, file) {
  if (!env.FYP_CAPTURE_DIR) return
  await mkdir(env.FYP_CAPTURE_DIR, { recursive: true })
  await locator.screenshot({ path: join(env.FYP_CAPTURE_DIR, file + '.png'), animations: 'disabled' })
}

try {
  student = await login('STUDENT')
  const admin = await login('ADMIN')
  assert.equal((await api('recommend/plan', student)).length, 0, '请使用无既有草稿的独立测试考生')
  const profile = await api('user/profile', student)
  assert.deepEqual([profile.province, profile.examYear, profile.category, profile.score], ['广东', 2025, '物理类', 600])
  const page = await pageFor(student)
  const recommended = page.waitForResponse(r => r.url().endsWith('/api/recommend/recommendation'))
  await page.goto(origin + '/recommend')
  const rec = (await (await recommended).json()).data
  const target = rec.layers.chong.items.find(t => t.eligibility === 'MATCH')
  assert.ok(target?.evidence?.history?.length >= 2)
  assert.ok(target.evidence.history.every(h => h.examYear < 2025))
  await page.locator('.layer-chong .rec-item').filter({ hasText: target.schoolName }).first()
    .getByRole('button', { name: '推荐依据' }).click()
  const drawer = page.getByRole('dialog', { name: '推荐依据' })
  await expect(drawer.locator('canvas')).toBeVisible({ timeout: 15000 })
  await expect(drawer.locator('tbody tr')).toHaveCount(target.evidence.history.length)
  await capture(drawer, 'evidence')
  await page.keyboard.press('Escape')
  await expect(drawer).toBeHidden()
  console.log('PASS 推荐依据', target.schoolName, target.majorName, target.evidence.history.length, '个可比年份')

  const simulated = page.waitForResponse(r => r.url().includes('/api/recommend/simulation?step=5'))
  await page.getByRole('button', { name: '分数变化模拟器' }).click()
  const sim = (await (await simulated).json()).data
  const dialog = page.getByRole('dialog', { name: '分数变化模拟器' })
  const at605 = sim.points.find(p => p.score === 605)
  assert.equal(sim.points.length, 11)
  assert.equal(sim.points.find(p => p.score === 600).rank, rec.candidate.rank)
  assert.equal(sim.assessedCount + sim.pendingCount, rec.matchedCount)
  for (const p of sim.points) assert.equal(p.chong + p.wen + p.bao, sim.assessedCount)
  await dialog.getByRole('button', { name: '提高模拟分数' }).click()
  await expect(dialog.locator('.point.active')).toContainText('605')
  await capture(dialog, 'simulation')
  const refreshed = page.waitForResponse(r => r.url().endsWith('/api/recommend/recommendation'))
  await dialog.getByText('应用分数并重新推荐').click()
  const after = (await (await refreshed).json()).data
  assert.equal(after.candidate.score, 605)
  assert.equal(after.candidate.rank, at605.rank)
  assert.deepEqual(await api('user/profile', student), profile)
  console.log('PASS 分数模拟', sim.assessedCount, '项，605 分对应', at605.rank, '位，档案未变')

  const firstItem = Object.fromEntries(['schoolName','schoolCode','majorName','majorCode','majorGroup','batch',
    'enrollType','subjectRequirement','majorNote'].map(k => [k, target[k] || '']))
  const { province, examYear, category, score, rank, subjectChoice } = rec.candidate
  const source = await api('recommend/plan', student, 'POST', {
    name: '方案优化联调', province, examYear, category, score, rankNo: rank, subjectChoice,
    firstItem: { ...firstItem, remark: '原志愿保留' }
  })
  drafts.add(source.id)
  const path = 'recommend/plan/' + source.id
  const original = await api(path, student)
  await page.goto(origin + '/plans')
  const previewed = page.waitForResponse(r => r.url().endsWith(path + '/optimization'))
  await page.getByRole('button', { name: '一键优化' }).click()
  const preview = (await (await previewed).json()).data
  assert.equal(preview.changed, true, preview.notes.join(' '))
  const panel = page.getByRole('dialog', { name: '志愿优化预览' })
  await expect(panel.getByText(/优化后 ·/)).toBeVisible()
  await capture(panel, 'optimization')
  const confirmed = page.waitForResponse(r => r.url().endsWith(path + '/optimization') && r.request().method() === 'POST')
  await panel.getByRole('button', { name: '确认生成新草稿' }).click()
  const result = await (await confirmed).json()
  assert.equal(result.code, 0, result.message)
  const newPlan = result.data
  assert.notEqual(newPlan.id, source.id)
  assert.equal(newPlan.status, 'DRAFT')
  drafts.add(newPlan.id)
  assert.equal(newPlan.items.length, preview.proposals.length)
  assert.ok(newPlan.items.length > 1 && newPlan.items.length <= 4)
  assert.ok(newPlan.items.some(it => it.remark === '原志愿保留'))
  await expect(panel).toBeHidden()
  await expect(page.locator('.desc').first()).toContainText(newPlan.name)
  assert.deepEqual(await api(path, student), original)
  console.log('PASS 优化前后', original.items.length, newPlan.items.length, '原方案与备注保持不变')

  const manager = await pageFor(admin)
  await manager.setViewportSize({ width: 1440, height: 2100 })
  await manager.goto(origin + '/admin')
  await manager.getByRole('tab', { name: '模型对照' }).click()
  const run = manager.waitForResponse(r => r.url().includes('/api/recommend/evaluate/backtest?'))
  await manager.getByRole('button', { name: '运行回测' }).click()
  const report = (await (await run).json()).data
  const common = report.comparison
  assert.ok(common.size > 0)
  assert.equal(common.size + Object.values(common.excluded).reduce((sum, n) => sum + n, 0), report.totalPredictions)
  assert.equal(Object.keys(common.metrics).length, 7)
  for (const model of Object.values(common.metrics)) {
    assert.equal(model.size, common.size)
    if (model.hardClassifier) continue
    assert.equal(model.calibration.reduce((sum, bin) => sum + bin.count, 0), common.size)
  }
  await expect(manager.getByRole('table', { name: '模型对照结果' }).locator('tbody tr')).toHaveCount(7)
  await expect(manager.getByRole('img', { name: /校准图/ })).toBeVisible()
  await capture(manager.locator('.experiment'), 'comparison')
  console.log('PASS 共同样本', common.size, '综合模型准确率', common.metrics.combined.accuracy)
  assert.deepEqual(errors, [])
} finally {
  await browser.close()
  for (const id of drafts) await api('recommend/plan/' + id, student, 'DELETE')
  if (drafts.size) assert.equal((await api('recommend/plan', student)).length, 0)
}
