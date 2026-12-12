import { test, expect } from '@playwright/test'

function fixture() {
  const probability = {
    size: 5, accuracy: 0.8, precision: 1, recall: 0.5, f1: 0.6667, auc: 0.9167, brier: 0.149, ece: 0.13,
    calibration: [
      { index: 2, count: 4, avgProbability: 0.25, cutoffPassRate: 0.25, gap: 0, smallSample: true },
      { index: 8, count: 1, avgProbability: 0.85, cutoffPassRate: 1, gap: -0.15, smallSample: true }
    ],
    buckets: [{ bucket: '冲', count: 4, avgProbability: 0.25, cutoffPassRate: 0.25, smallSample: true }]
  }
  return {
    province: '广东', category: '物理类', targetYear: 2025, totalPredictions: 9,
    historyYears: '2022~2024', totalTargetsWithHistory: 1, sampledTargets: 1, aggregationStrategy: 'MEDIAN',
    config: { weightRank: 0.6, weightLine: 0.4, ratios: [0.7, 1.3], decisionThreshold: 0.5,
      calibrationBins: 10, smallSampleThreshold: 30, thresholdBao: 0.7, thresholdWen: 0.35 },
    comparison: {
      size: 5, targets: 1, schools: 1, coverage: 0.5556, positives: 2, olderBaselineTargets: 0, maxRank: 31000,
      excluded: { missingRanking: 0, invalidCutoff: 0, outOfRange: 2, invalidRank: 1, missingLine: 1 },
      warnings: ['共同样本不足 30 个目标'], sampleId: 'calibration-sample',
      metrics: {
        combined: probability,
        rank: { ...probability, calibration: [{ index: 1, count: 5, avgProbability: 0.12, cutoffPassRate: 0.4, gap: -0.28, smallSample: true }] },
        lineDiff: probability,
        baselineLastYear: { hardClassifier: true, size: 5, accuracy: 0.8, precision: 1, recall: 0.5, f1: 0.6667 },
        fixed25: { ...probability, weightRank: 0.25, weightLine: 0.75 },
        fixed50: { ...probability, weightRank: 0.5, weightLine: 0.5 },
        fixed75: { ...probability, weightRank: 0.75, weightLine: 0.25 }
      }
    }
  }
}

async function open(page, respond) {
  await page.addInitScript(() => {
    localStorage.setItem('token', 'test-only')
    localStorage.setItem('user', JSON.stringify({ role: 'ADMIN', username: 'admin' }))
  })
  const defaults = {
    '/user/admin/users': { records: [], total: 0 },
    '/data/admin/configs': [], '/data/coverage': [],
    '/data/admin/trend/options': { categories: [], years: [] },
    '/data/admin/trend': { years: [] }
  }
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const url = new URL(route.request().url())
    const path = url.pathname.slice(4)
    const json = path === '/recommend/evaluate/backtest' ? respond(url) : { code: 0, data: defaults[path] || {} }
    await route.fulfill({ json })
  })
  await page.goto('/admin')
  await page.getByRole('tab', { name: '模型对照' }).click()
  return page.getByRole('tabpanel', { name: '模型对照' })
}

test('回测使用共同样本，硬分类基线没有概率指标，切换模型同步更新校准图', async ({ page }) => {
  const queries = []
  const panel = await open(page, url => {
    queries.push(Object.fromEntries(url.searchParams))
    return { code: 0, data: fixture() }
  })
  expect(queries).toHaveLength(0)
  await panel.getByRole('button', { name: '运行回测' }).click()
  await expect(panel.getByText('5 / 9', { exact: true })).toBeVisible()
  expect(queries).toEqual([{ province: '广东', category: '物理类', targetYear: '2025', sampleSize: '300' }])
  await expect(panel.getByText('模拟位次越界 2')).toBeVisible()
  await expect(panel.getByText('共同样本不足 30 个目标')).toBeVisible()
  const table = panel.getByRole('table', { name: '模型对照结果' })
  await expect(table.locator('tbody tr')).toHaveCount(7)
  await expect(table.getByRole('row', { name: /最近可比年份基线/ }).getByText('—')).toHaveCount(3)
  await expect(table.getByText('固定权重 0.75 / 0.25')).toBeVisible()
  const bins = panel.getByRole('table', { name: '概率校准分箱' })
  await expect(bins.locator('tbody tr')).toHaveCount(10)
  await expect(bins.getByText('-15.00')).toBeVisible()
  const plot = panel.getByRole('img', { name: /校准图/ })
  await expect(plot.locator('circle')).toHaveCount(2)
  await panel.locator('.el-select__wrapper').filter({ has: page.getByRole('combobox', { name: '校准模型' }) }).click()
  await expect(page.getByRole('option', { name: /最近可比年份基线/ })).toHaveCount(0)
  await page.getByRole('option', { name: '位次法' }).click()
  await expect(plot.locator('circle')).toHaveCount(1)
  await expect(bins.getByText('-28.00')).toBeVisible()
  await panel.getByText('数据版本与抽样依据').click()
  await expect(panel.getByText(/calibration-sample/)).toBeVisible()
  await panel.getByRole('spinbutton').fill('50')
  await panel.getByRole('spinbutton').blur()
  await expect(panel.getByText(/上次回测结果/)).toBeVisible()
  await expect(table).toBeVisible()
  expect(queries).toHaveLength(1)
})

test('回测空样本和失败时清除旧指标，保留重试入口', async ({ page }) => {
  const noSamples = fixture()
  Object.assign(noSamples.comparison, {
    size: 0, targets: 0, schools: 0, coverage: 0, positives: 0, maxRank: null,
    excluded: { missingRanking: 9, invalidCutoff: 0, outOfRange: 0, invalidRank: 0, missingLine: 0 },
    warnings: ['没有共同有效样本']
  })
  const responses = [
    { code: 0, data: fixture() }, { code: 0, data: noSamples },
    { code: 400, message: '目标年份没有足够的可比记录' }, { code: 0, data: {} }, { code: 0, data: fixture() }
  ]
  const panel = await open(page, () => responses.shift())
  const run = panel.getByRole('button', { name: '运行回测' })
  const table = panel.getByRole('table', { name: '模型对照结果' })
  await run.click()
  await expect(table).toBeVisible()
  await run.click()
  await expect(panel.getByText('没有共同有效样本')).toBeVisible()
  await expect(table).toHaveCount(0)
  await expect(panel.getByText('无有效一分一段 9')).toBeVisible()
  await run.click()
  await expect(panel.getByText('目标年份没有足够的可比记录')).toBeVisible()
  await expect(panel.getByText('无有效一分一段 9')).toHaveCount(0)
  await run.click()
  await expect(panel.getByText(/回测结果不完整/)).toBeVisible()
  await run.click()
  await expect(table).toBeVisible()
})
