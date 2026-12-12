import { expect, test } from '@playwright/test'

const candidate = { province: '广东', examYear: 2026, category: '物理类', score: 600, rank: 30000 }
const targets = [
  { schoolName: '示例大学', majorName: '数学', majorGroup: '201', majorCode: '01', batch: '本科批' },
  { schoolName: '另一所大学', majorName: '统计', majorGroup: '209', majorCode: '03', batch: '本科批' }
]
const version = { modelVersion: 'm1', dataVersion: 'v1', matchedCount: 151, pendingCount: 1, planCoverage: 'PARTIAL' }

function report(step) {
  const a = { bucket: '稳', probabilityPercent: 65 }
  const b = { bucket: '保', probabilityPercent: 86.3 }
  return { ...version, baseScore: 600, assessedCount: 150, targets, points: [
    { score: 600 - step, rank: null, estimates: [] },
    { score: 600, rank: 30000, chong: 80, wen: 30, bao: 40, estimates: [a, b] },
    { score: 600 + step, rank: 27500, chong: 70, wen: 28, bao: 52, estimates: [b, b] }
  ] }
}

async function visit(page, simulate = report) {
  const calls = []
  const queries = []
  const writes = []
  await page.addInitScript(() => {
    localStorage.setItem('user', JSON.stringify({ role: 'STUDENT', username: 'sample' }))
    localStorage.setItem('token', 'sample')
  })
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const req = route.request()
    const url = new URL(req.url())
    const path = url.pathname.slice(4)
    const filters = { categories: [{ value: '物理类' }], batches: [{ value: '本科批' }] }
    let data = {
      '/user/profile': { ...candidate, rankNo: 30000, targetBatch: '本科批' }, '/data/notice': {}, '/data/coverage': [],
      '/data/score/filters': filters, '/data/major/filters': filters, '/data/major/page': { records: [] },
      '/data/university/page': { records: [] }, '/recommend/plan': [], '/recommend/ai/status': { enabled: false }
    }[path]
    if (path === '/recommend/recommendation') {
      const body = req.postDataJSON()
      calls.push(body)
      data = { ...version, candidatePool: 700, candidate: { ...candidate, score: body.score, rank: body.rank ?? 27500 },
        layers: { chong: { items: [] }, wen: { items: [targets[0]], count: 1 }, bao: { items: [targets[1]], count: 1 } } }
    } else if (path === '/recommend/simulation') {
      queries.push(req.postDataJSON())
      data = await simulate(Number(url.searchParams.get('step')))
    } else if (req.method() !== 'GET') writes.push(path)
    return route.fulfill({ json: { code: 0, data } })
  })
  await page.goto('/recommend')
  await page.getByRole('button', { name: '分数变化模拟器' }).click()
  return { dialog: page.getByRole('dialog', { name: '分数变化模拟器' }), calls, queries, writes }
}

test('模拟分档数量不限于页面展示条数，跟踪目标和拖动分数无需额外查询，应用后清空旧位次', async ({ page }) => {
  const { dialog, calls, queries, writes } = await visit(page)
  await expect(dialog).toContainText('全部 150 个可评估项目')
  await expect(dialog).toContainText('30,000 位')
  await expect(dialog.getByText('应用分数并重新推荐')).toBeDisabled()
  await dialog.getByRole('button', { name: '提高模拟分数' }).click()
  await expect(dialog).toContainText('前进 2,500 位')
  await expect(dialog.locator('.counts .bao')).toContainText('+12')
  await expect(dialog.locator('.active .estimate')).toContainText('86.3%')
  await dialog.locator('.target .el-select__wrapper').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '另一所大学' }).click()
  await dialog.getByText('回到基准').click()
  await expect(dialog.locator('.active .estimate')).toContainText('86.3%')
  await dialog.getByRole('slider').press('ArrowRight')
  await expect(dialog.locator('.value')).toContainText('605 分')
  expect(queries).toHaveLength(1)
  expect(queries[0]).toMatchObject({ ...candidate, batch: '本科批', usePreferences: true })
  expect(calls).toHaveLength(1)
  await dialog.getByText('应用分数并重新推荐').click()
  await expect(page.locator('.result-card')).toContainText('605 分 / 27500 位')
  expect(calls[1]).toMatchObject({ score: 605, province: '广东', examYear: 2026 })
  expect(calls[1]).not.toHaveProperty('rank')
  expect(writes).toEqual([])
})

test('缺位次不展示虚构结果，切步长保留基准，手机关闭后不改原成绩', async ({ page }) => {
  const { dialog, calls } = await visit(page)
  await dialog.getByRole('button', { name: '降低模拟分数' }).click()
  await expect(dialog).toContainText('暂不分档')
  await expect(dialog.getByText('应用分数并重新推荐')).toBeDisabled()
  await dialog.getByText('每档 1 分', { exact: true }).click()
  await expect(dialog.locator('.point').last()).toContainText('601')
  await expect(dialog.locator('.value')).toContainText('600 分')
  await page.setViewportSize({ width: 375, height: 800 })
  await expect.poll(() => dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
  await dialog.locator('.point').last().click()
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('.result-card')).toContainText('600 分 / 30000 位')
  expect(calls).toHaveLength(1)
})

test('推荐数据版本变化时停止模拟，迟到的响应不能覆盖最新步长', async ({ page }) => {
  let release
  const slow = new Promise(resolve => { release = resolve })
  const { dialog } = await visit(page, async step => {
    if (step === 5) return { ...report(step), dataVersion: 'v2' }
    if (step === 1) await slow
    return report(step)
  })
  await expect(dialog.getByRole('alert')).toContainText('重新生成推荐')
  await expect(dialog.locator('.point')).toHaveCount(0)
  await dialog.getByText('每档 1 分', { exact: true }).click()
  await dialog.getByText('每档 10 分').click()
  await expect(dialog.locator('.point').last()).toContainText('610')
  const finished = page.waitForResponse(r => r.url().endsWith('simulation?step=1'))
  release()
  await (await finished).finished()
  await page.evaluate(() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))))
  await expect(dialog.locator('.point').last()).toContainText('610')
})
