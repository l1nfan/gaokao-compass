import { test, expect } from '@playwright/test'

const candidate = { province: '广东', category: '物理类', examYear: 2026, score: 600, rank: 30000 }
const evidence = {
  history: [
    { examYear: 2023, minRank: 29000, minScore: 606, batch: '本科批', majorGroup: '207', controlLine: 439, lineDiff: 167 },
    { examYear: 2025, minRank: 31500, minScore: 598, batch: '本科批', majorGroup: '201', controlLine: 436, lineDiff: 162 }
  ],
  weightRank: 0.6, weightLine: 0.4, rankSigma: 1650, scoreSigma: 6, lineSourceYear: 2025,
  controlLineYear: 2025, thresholdBao: 0.78, thresholdWen: 0.32, strategy: 'MEDIAN'
}
const scored = {
  schoolName: '示例大学', majorName: '计算机科学与技术', batch: '本科批', majorGroup: '201', eligibility: 'MATCH',
  baseYear: 2025, predictedRank: 31500, predictedCutoffScore: 598, probabilityPercent: 74.4,
  pRank: 0.82, pLine: 0.63, bucket: '稳', evidence, historyScope: '2 年（2023/2025） · 跨年映射',
  mappedSources: ['2023 年 示例大学 · 计算机类 · 本科批 · 207 组']
}

async function load(page, item, pending = []) {
  await page.addInitScript(() => {
    localStorage.setItem('token', 'example-session')
    localStorage.setItem('user', JSON.stringify({ role: 'STUDENT', username: 'example' }))
  })
  const empty = { count: 0, items: [] }
  const filters = { categories: [{ value: '物理类' }], batches: [{ value: '本科批' }] }
  const responses = {
    '/user/profile': { ...candidate, rankNo: candidate.rank }, '/data/notice': {}, '/data/coverage': [],
    '/recommend/ai/status': { enabled: false }, '/recommend/plan': [], '/data/score/filters': filters,
    '/data/major/filters': filters, '/data/major/page': { records: [] }, '/data/university/page': { records: [] },
    '/recommend/recommendation': {
      candidate, matchedCount: 1 + pending.length, pendingCount: pending.length, candidatePool: 2,
      layers: { chong: empty, wen: { count: 1, items: [item] }, bao: empty, pending: { count: pending.length, items: pending } }
    }
  }
  await page.route(url => url.pathname.startsWith('/api/'), route => {
    const path = new URL(route.request().url()).pathname.slice(4)
    return route.fulfill({ json: { code: 0, data: responses[path] } })
  })
  await page.goto('/recommend')
  await page.locator('.layer-wen').getByRole('button', { name: '推荐依据' }).click()
  return page.getByRole('dialog', { name: '推荐依据' })
}

test('推荐依据展示原始门槛、跨年映射、缺失年份和当次模型参数', async ({ page }) => {
  const drawer = await load(page, scored)
  await expect(drawer).toContainText('领先 1,500 位')
  await expect(drawer).toContainText('高出 2 分')
  await expect(drawer).toContainText('74.4%')
  await expect(drawer.getByRole('img', { name: /2024 年无可比记录/ }).locator('canvas')).toBeVisible()
  const table = drawer.getByRole('table', { name: '历年录取明细' })
  await expect(table.locator('tbody tr')).toHaveCount(2)
  await expect(table).toContainText('+162')
  await expect(drawer).toContainText('2023 年 示例大学 · 计算机类')
  await expect(drawer).toContainText('权重 60%')
  await expect(drawer).toContainText('概率 63%')
  await expect(drawer).toContainText('权重 40%')
  await expect(drawer).toContainText('436 + 162 = 598 分')
  await expect(drawer).toContainText('沿用 2025 年控制线')
  await expect(drawer).toContainText('达到 78% 为保')
  await page.setViewportSize({ width: 375, height: 780 })
  await expect.poll(() => drawer.locator('.evidence-body').evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true)
})

test('四舍五入达到保档边界时，按实际分档说明尚未达到门槛', async ({ page }) => {
  const drawer = await load(page, { ...scored, probabilityPercent: 78 })
  await expect(drawer.locator('.summary strong')).toHaveText('<78%')
  await expect(page.locator('.rec-prob')).toHaveText('<78%')
})

test('仅位次法展示实际权重，切至待评估志愿不残留图表或概率', async ({ page }) => {
  const rankOnly = {
    ...scored, predictedRank: 29000, predictedCutoffScore: null, pRank: 0.34, pLine: null, probabilityPercent: 34,
    referenceOnly: true, evidence: { ...evidence, weightRank: 1, weightLine: 0, controlLineYear: null,
      lineSourceYear: null, scoreSigma: null, history: evidence.history.map(row => ({ ...row, minRank: 29000, controlLine: null, lineDiff: null })) }
  }
  const pending = { schoolName: '另一所大学', majorName: '数据科学', reason: '近三年可比的录取记录不足两年' }
  const drawer = await load(page, rankOnly, [pending])
  await expect(drawer.locator('canvas')).toBeVisible()
  await expect(drawer).toContainText('历史模拟概率')
  await expect(drawer).toContainText('落后 1,000 位')
  await expect(drawer).toContainText('权重 100%')
  await expect(drawer).toContainText('仅使用位次法')
  await expect(drawer).not.toContainText('沿用')
  await page.keyboard.press('Escape')
  await expect(drawer).toBeHidden()
  await page.locator('.layer-pending').getByRole('button', { name: '推荐依据' }).click()
  await expect(drawer).toContainText(pending.reason)
  await expect(drawer).not.toContainText('34%')
  await expect(drawer.locator('canvas')).toHaveCount(0)
})
