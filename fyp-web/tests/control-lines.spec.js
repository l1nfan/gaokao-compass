import { test, expect } from '@playwright/test'

test('西藏只展示控制线，切换省份后不沿用旧位次或发起无数据换算', async ({ page }) => {
  const tibet = 'https://www.xizang.gov.cn/xwzx_406/bmkx/202506/t20250626_486252.html'
  const xinjiang = 'https://www.xjzk.gov.cn/c/2025-06-25/494441.shtml'
  const tibetCalls = []
  const queries = []
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const { pathname, searchParams } = new URL(route.request().url())
    const province = searchParams.get('province')
    const path = pathname.split('/').pop()
    if (province === '西藏') tibetCalls.push(path)
    if (path === 'score-to-rank') queries.push([province, searchParams.get('score')])
    const endpoints = {
      notice: {}, coverage: [],
      options: {
        provinces: ['广东', '西藏', '新疆'].map(value => ({ value })),
        years: [{ value: '2025' }],
        categories: [{ value: province === '广东' ? '物理类' : '文科', count: province === '西藏' ? 0 : 10 }]
      },
      'control-lines': {
        广东: [{ batch: '本科批', controlLine: 436 }],
        西藏: [{ batch: '本科一批·A类考生', controlLine: 338, sourceUrl: tibet },
          { batch: '本科一批·B类考生', controlLine: 410, sourceUrl: tibet }],
        新疆: [{ batch: '本科一批·普通类', controlLine: 451, sourceUrl: xinjiang },
          { batch: '本科一批·单列类', controlLine: 382, sourceUrl: xinjiang }]
      }[province],
      page: { total: 1, records: [{ score: 600 }] },
      'score-to-rank': { score: searchParams.get('score'), rankRange: '1234-1240' },
      'rank-to-score': { score: 599 }
    }
    await route.fulfill({ json: { code: 0, data: endpoints[path] } })
  })
  const selectProvince = async text => {
    await page.locator('.el-form-item').filter({ hasText: '考生省份' }).locator('.el-select__wrapper').click()
    await page.locator('.el-select-dropdown__item:visible').getByText(text, { exact: true }).first().click()
  }
  await page.goto('/ranking')
  const result = page.locator('.convert-card').first().locator('.result')
  await expect(result).toContainText('1234-1240')
  await page.getByPlaceholder('输入分数').fill('579.5')
  await expect(result).toContainText('1234-1240')
  await expect(page.getByText('上次查询 600 分')).toBeVisible()
  await page.getByPlaceholder('输入分数').press('Enter')
  await expect(page.getByText('请输入整数分数')).toBeVisible()
  expect(queries).toHaveLength(1)
  await page.getByPlaceholder('输入分数').fill('579')
  await page.getByRole('button', { name: '查询位次' }).click()
  await expect(result).toContainText('579')

  await selectProvince('西藏')
  await expect(page.getByText(/无法换算分数与位次/)).toBeVisible()
  await expect(page.locator('.cl-tag')).toHaveText(['本科一批·A类考生 338 分', '本科一批·B类考生 410 分'])
  await expect(page.getByRole('link', { name: '查看控制线来源' })).toHaveAttribute('href', tibet)
  await expect(page.locator('.convert-card, .el-table')).toHaveCount(0)
  expect(tibetCalls).toEqual(['options', 'control-lines'])

  await selectProvince('新疆')
  await expect(page.getByText(/现有分段未标明计划类型/)).toBeVisible()
  await expect(page.locator('.cl-tag')).toHaveText(['本科一批·普通类 451 分', '本科一批·单列类 382 分'])
  await expect(page.getByRole('link', { name: '查看控制线来源' })).toHaveAttribute('href', xinjiang)
  await selectProvince('广东')
  await expect(result).toContainText('579')
  await expect(page.locator('.cl-tag')).toHaveText('本科批 436 分')
  await expect(page.getByRole('link', { name: '查看控制线来源' })).toHaveCount(0)
  expect(queries.at(-1)).toEqual(['广东', '579'])
})

test('两种换算在编辑和等待时保留原表格，过期响应不覆盖结果', async ({ page }) => {
  let resume
  const pending = new Promise(resolve => { resume = resolve })
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const { pathname, searchParams } = new URL(route.request().url())
    const score = searchParams.get('score')
    const rank = searchParams.get('rank')
    if (score === '510' || rank === '20000') await pending
    const data = {
      options: { categories: [{ value: '物理类' }] },
      'control-lines': [], page: { total: 1, records: [{ score: 600 }] },
      'score-to-rank': { score, rankRange: score === '600' ? '1200-1250' : '212345-214567' },
      'rank-to-score': { score: rank === '10000' ? 605 : 585 }
    }[pathname.split('/').pop()]
    await route.fulfill({ json: { code: 0, data } })
  })
  await page.goto('/ranking')
  const cards = page.locator('.convert-card')
  const score = page.getByPlaceholder('输入分数')
  const rank = page.getByPlaceholder('输入位次')
  const layout = () => page.locator('.convert-card, .convert-card table, .el-table').evaluateAll(rows =>
    rows.map(el => [el.offsetTop, el.offsetWidth, el.offsetHeight]))
  await expect(cards.first()).toContainText('1200-1250')
  await expect(cards.last()).toContainText('605')
  const before = await layout()
  await score.clear()
  await rank.fill('20000')
  await expect(cards.first()).toContainText('上次查询 600 分')
  await expect(cards.last()).toContainText('上次查询 10000 名')
  expect(await layout()).toEqual(before)
  await score.fill('510')
  await score.press('Enter')
  await rank.press('Enter')
  await expect(cards.locator('.result[aria-busy="true"]')).toHaveCount(2)
  await expect(cards.first()).toContainText('1200-1250')
  await expect(cards.last()).toContainText('605')
  expect(await layout()).toEqual(before)
  await score.fill('520')
  const late = page.waitForResponse(r => r.url().includes('score=510'))
  resume()
  await (await late).finished()
  await expect(cards.last()).toContainText('585')
  await expect(cards.first()).toContainText('1200-1250')
  await score.press('Enter')
  await expect(cards.first()).toContainText('212345-214567')
  await expect(cards.getByText(/上次查询/)).toHaveCount(0)
  expect(await layout()).toEqual(before)
})
