import { test, expect } from '@playwright/test'

test('导入页按批次核对空缺，显示原件和推算口径', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('token', 'test-only')
    localStorage.setItem('user', JSON.stringify({ role: 'ADMIN', username: 'admin' }))
  })
  const responses = {
    '/user/admin/users': { records: [], total: 0 },
    '/data/admin/configs': [],
    '/data/admin/trend/options': { categories: [], years: [] },
    '/data/admin/trend': { years: [] },
    '/data/admin/import/status': {
      imports: [{ dataset: 'school_score', rowCount: 4250, note: '物理类原表', sourceUrl: 'https://eea.gd.gov.cn/' }]
    }
  }
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const url = new URL(route.request().url())
    const path = url.pathname.slice(4)
    let data = responses[path] || {}
    if (path === '/data/admin/import/coverage') {
      data = url.searchParams.get('examYear') === '2026' ? [
        { category: '物理类', batch: '本科批', dataset: 'school_score', scopeStatus: 'PARTIAL', recordCount: 4250, incomplete: 3 },
        { category: '物理类', batch: '本科批', dataset: 'plan', scopeStatus: 'PARTIAL', recordCount: 312, incomplete: 0 }
      ] : []
    }
    await route.fulfill({ json: { code: 0, data } })
  })
  await page.goto('/admin')
  await page.getByRole('tab', { name: '数据导入' }).click()
  const table = page.getByRole('tabpanel', { name: '数据导入' })
  await expect(table.getByText('缺字段 3')).toBeVisible()
  await expect(table.getByText('未收录', { exact: true })).toHaveCount(2)
  await expect(table.getByText('查看原件')).toHaveAttribute('href', 'https://eea.gd.gov.cn/')
  const year = table.getByRole('spinbutton')
  await year.fill('2024')
  await year.blur()
  await expect(table.getByText('该省份、年份暂无覆盖记录')).toBeVisible()
  await expect(table.getByText('缺字段 3')).toHaveCount(0)
})
