import { test, expect } from '@playwright/test'

const before = { total: 1, schoolCount: 1, maxSchoolSharePercent: 100, chong: 1, wen: 0, bao: 0, unknown: 0, riskLevel: '高风险' }
const after = { ...before, total: 2, schoolCount: 2, maxSchoolSharePercent: 50, bao: 1, riskLevel: '偏高', tips: ['仍需补充稳档'] }
const first = { sortOrder: 1, schoolName: '甲校', majorName: '数学', batch: '本科批', eligibility: 'MATCH', bucket: '冲', probability: 0.2 }
const extra = { ...first, sortOrder: 2, schoolName: '乙校', majorGroup: '211', majorNote: '数学教育方向', bucket: '保', probability: 0.83 }
const source = { id: 1, planId: 1, name: '原方案', status: 'CONFIRMED', gradient: before, items: [first] }
const draft = { id: 2, planId: 2, name: '原方案（优化）', status: 'DRAFT', gradient: after, items: [first, extra] }
const preview = {
  planId: 1, name: source.name, before, after, changed: true, fingerprint: 'a'.repeat(64),
  notes: ['当年招生计划未确认完整，可能还有其他选择。'], modelVersion: 'v3', dataVersion: '2026-01',
  proposals: [
    { previousOrder: 1, item: first, reason: '保留' },
    { previousOrder: null, item: extra, reason: '补充保底志愿，与已有专业相同', city: '深圳', tuition: 5000 }
  ]
}

async function openPlans(page, onOptimization) {
  await page.addInitScript(() => {
    localStorage.setItem('token', 'optimization-session')
    localStorage.setItem('user', JSON.stringify({ role: 'STUDENT', username: 'test' }))
  })
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const request = route.request()
    const url = new URL(request.url())
    if (url.pathname === '/api/recommend/plan/1/optimization') {
      return route.fulfill({ json: await onOptimization(request, url) })
    }
    const data = {
      '/api/recommend/plan': [source],
      '/api/recommend/plan/1/assessment': source,
      '/api/recommend/plan/2/assessment': draft,
      '/api/recommend/ai/status': { enabled: false }
    }[url.pathname] ?? {}
    await route.fulfill({ json: { code: 0, data } })
  })
  await page.goto('/plans')
  await page.getByRole('button', { name: '一键优化' }).click()
  return page.getByRole('dialog', { name: '志愿优化预览' })
}

test('已确认方案可预览，取消不写入，确认仅提交指纹并切换到新草稿', async ({ page }) => {
  const submitted = []
  const pending = Promise.withResolvers()
  const dialog = await openPlans(page, request => {
    if (request.method() === 'GET') return { code: 0, data: preview }
    submitted.push(request.postDataJSON())
    return pending.promise
  })
  await expect(dialog).toContainText('优化前 · 1 项')
  await expect(dialog).toContainText('优化后 · 2 项')
  await expect(dialog).toContainText('补充保底志愿')
  await expect(dialog).toContainText('数学教育方向')
  await expect(dialog).toContainText('仍需补充稳档')
  await dialog.getByRole('button', { name: '取消' }).click()
  await expect(dialog).toBeHidden()
  expect(submitted).toHaveLength(0)
  await page.getByRole('button', { name: '一键优化' }).click()
  const apply = dialog.getByRole('button', { name: '确认生成新草稿' })
  await apply.click()
  await expect.poll(() => submitted).toEqual([{ fingerprint: preview.fingerprint }])
  await expect(apply).toBeDisabled()
  await expect(dialog.getByRole('button', { name: '取消' })).toBeDisabled()
  pending.resolve({ code: 0, data: draft })
  await expect(dialog).toBeHidden()
  await expect(page.locator('.desc').first()).toContainText('原方案（优化）')
  await expect(page.getByRole('button', { name: '重新评估' })).toBeEnabled()
  await page.locator('.toolbar .el-select__wrapper').first().click()
  await expect(page.locator('.el-select-dropdown__item:visible').filter({ hasText: '原方案（已确认）' })).toBeVisible()
})

test('方案变更后废弃旧指纹，重新预览显示无可优化原因', async ({ page }) => {
  const refreshes = []
  const dialog = await openPlans(page, (request, url) => {
    if (request.method() === 'POST') return { code: 400, message: '方案已变化，请重新预览' }
    refreshes.push(url.searchParams.get('refresh'))
    return { code: 0, data: refreshes.length === 1 ? preview : {
      ...preview, changed: false, fingerprint: null, proposals: [], notes: ['没有可用的当年招生计划，暂不自动优化。']
    } }
  })
  const apply = dialog.getByRole('button', { name: '确认生成新草稿' })
  await apply.click()
  await expect(dialog).toContainText('方案已变化')
  await expect(apply).toHaveCount(0)
  await dialog.getByRole('button', { name: '重新预览' }).click()
  await expect(dialog).toContainText('没有可用的当年招生计划')
  await expect(apply).toHaveCount(0)
  expect(refreshes).toEqual([null, 'true'])
})
