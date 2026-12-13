import { test, expect } from '@playwright/test'

// 只使用浏览器内的模拟接口，不依赖真实账号，也不调用邮件或外部 AI 服务。
const scope = { province: '广东', category: '物理类', examYear: 2026 }
const candidate = { ...scope, score: 600, rank: 30000 }
const item = { id: 2, schoolName: '测试大学', majorName: '计算机', batch: '本科批', majorGroup: '201', majorCode: '03', enrollType: '普通类', is985: true, is211: 1, bucket: '保', probability: 0.8 }
const draft = {
  ...scope, id: 101, planId: 101, name: '方案甲', status: 'DRAFT', score: 600, rankNo: 30000,
  items: [item], gradient: { total: 1, bao: 1, tips: [] }, probabilities: { average: 0.8 }
}
const options = (...values) => values.map(value => ({ value }))
const filters = { provinces: options('广东', '北京'), years: options(2026, 2025), categories: options('物理类') }

async function setup(page, handlers, login = true) {
  if (login) {
    await page.addInitScript(role => {
      localStorage.setItem('token', 'test-session')
      localStorage.setItem('user', JSON.stringify({ role, username: 'student' }))
    }, login === true ? 'STUDENT' : login)
  }
  const defaults = {
    '/data/notice': {}, '/data/coverage': [], '/user/parent/parents': [], '/recommend/ai/status': { enabled: true }, '/user/profile': { ...scope, score: 600, rankNo: 30000 },
    '/recommend/plan': [draft], '/data/score/filters': filters, '/data/major/filters': filters,
    '/data/university/page': { records: [] }, '/data/major/page': { records: [] }
  }
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const req = route.request()
    const url = new URL(req.url())
    const path = url.pathname.slice(4)
    const handler = handlers[path] ?? defaults[path]
    if (!handler) return route.fulfill({ status: 404, json: { message: path } })
    const data = typeof handler === 'function' ? await handler(req, url.searchParams) : handler
    if (data.error) return route.fulfill(data.error)
    await route.fulfill({ json: { code: 0, data } })
  })
}

async function select(page, locator, text) {
  await locator.locator('.el-select__wrapper').click()
  await page.locator('.el-select-dropdown__item:visible').getByText(text, { exact: true }).first().click()
}
const field = (page, label) => page.locator('.el-form-item').filter({ has: page.locator('label', { hasText: new RegExp('^' + label + '$') }) })

test('部分计划单列历史参考，不计入分档，缺少两年时仍能查历史门槛和对应资料', async ({ page }) => {
  const empty = { items: [], count: 0 }
  const history = { items: [{ schoolName: '旧校', majorName: '统计学', minRank: 32500, minScore: 599,
    batch: '本科批', category: '物理类', examYear: 2025, majorGroup: '215', referenceOnly: true }],
    count: 1, matchedCount: 1 }
  let search = 0
  const queries = []
  await setup(page, {
    '/data/coverage': [
      { ...scope, dataset: 'plan', status: 'PARTIAL' },
      { ...scope, examYear: 2025, dataset: 'plan', status: 'UNKNOWN' }
    ],
    '/data/major/page': (req, params) => {
      const year = Number(params.get('examYear'))
      queries.push(year)
      return { records: [{ majorName: year === 2026 ? '网络安全' : '统计学' }] }
    },
    '/recommend/recommendation': req => {
      expect(req.postDataJSON().examYear).toBe(2026)
      const pending = search++ ? empty : { count: 1, items: [{ schoolName: '新大学', majorName: '网络安全',
        baseYear: 2025, baseMinRank: 33200, baseMinScore: 598, reason: '近三年可比的录取记录不足两年',
        historyScope: '1 年（2025） · 跨年映射', mappedSources: ['2025 年 新大学 · 信息安全 · 本科批 · 207 组'] }] }
      return { candidate, candidatePool: 1, planCoverage: 'PARTIAL', matchedCount: pending.count,
        pendingCount: pending.count, historicalReferences: history, layers: { chong: empty, wen: empty, bao: empty, pending } }
    }
  })
  await page.goto('/recommend')
  const planned = page.locator('.layer-pending')
  await expect(planned).toContainText('33200 位')
  expect(queries.sort()).toEqual([2025, 2026])
  await expect(page.getByText(/历史参考 · 1 项未匹配到当年计划/)).toBeVisible()
  await expect(planned).not.toContainText('模型概率')
  await planned.getByText('查看跨年对应记录').click()
  await expect(planned.getByText(/2025 年 新大学/)).toBeVisible()
  const references = page.locator('.historical-references')
  await references.locator('summary').click()
  await expect(references.getByText(/统计学/)).toBeVisible()
  await expect(references.getByRole('button')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '加入志愿表' })).toHaveCount(1)
  await page.getByRole('button', { name: '生成推荐' }).click()
  await expect(page.locator('.layer-card')).toHaveCount(0)
  await expect(references.getByText(/32500 位/)).toBeVisible()
  await expect(page.getByText('生成解读')).toHaveCount(0)
})

test('修改分数保留旧推荐并锁定操作，自动生成后新方案使用本次成绩', async ({ page }) => {
  let created
  let release
  const delayed = new Promise(resolve => { release = resolve })
  await setup(page, {
    '/recommend/recommendation': async req => {
      const { score, rank } = req.postDataJSON()
      if (score === 500) await delayed
      return { candidate: { ...candidate, score, rank: rank ?? 181455 },
        layers: { chong: { items: [] }, wen: { items: [] }, bao: { items: [item], count: 1 } } }
    },
    '/recommend/plan': req => {
      if (req.method() === 'GET') return []
      created = req.postDataJSON()
      return draft
    },
    '/recommend/plan/101/item': draft
  })
  await page.goto('/recommend')
  const card = page.locator('.rec-title')
  await expect(card).toContainText('985')
  await expect(card).toContainText('211')
  const score = field(page, '分数').locator('input')
  await score.fill('500')
  await score.blur()
  await expect(page.locator('.result-card')).toHaveAttribute('aria-busy', 'true')
  await expect(card).toContainText('测试大学')
  await expect(page.locator('.result-card')).toContainText('上次推荐')
  for (const name of ['生成解读', '加入志愿表', '推荐依据', '分数变化模拟器']) {
    await expect(page.getByRole('button', { name })).toBeDisabled()
  }
  release()
  await expect(page.locator('.result-card')).toContainText('181455 位')
  await page.getByRole('button', { name: '加入志愿表' }).click()
  await page.getByPlaceholder('输入新方案名称，保存时自动创建').fill('新方案')
  await page.getByRole('button', { name: '确认加入' }).click()
  await expect.poll(() => created).toMatchObject({ ...scope, score: 500, rankNo: 181455,
    firstItem: { schoolName: '测试大学', majorName: '计算机', majorGroup: '201', majorCode: '03', enrollType: '普通类' } })
})

test('智能推荐自动合并连续编辑，以考生选科筛选，失败时保留上次结果并可重试', async ({ page }) => {
  const calls = []
  await setup(page, {
    '/user/profile': { ...scope, score: 600, subjectChoice: '物理+化学' },
    '/recommend/recommendation': req => {
      const body = req.postDataJSON()
      calls.push(body)
      if (body.enrollType === '失败') return { error: { json: { code: 1, message: '当前没有匹配项' } } }
      const empty = { items: [], count: 0 }
      return { candidate: { ...candidate, ...body }, layers: { chong: empty, wen: empty, bao: empty } }
    }
  })
  await page.goto('/recommend')
  const card = page.locator('.result-card')
  await expect(card).toContainText('物理+化学')
  await expect(field(page, '选科要求')).toHaveCount(0)
  await select(page, field(page, '考生选科'), '地理')
  await page.keyboard.press('Escape')
  await expect(card).toContainText('物理+化学+地理')
  expect(calls.at(-1)).not.toHaveProperty('subjectRequirement')
  const type = field(page, '招生类型').locator('input')
  await type.fill('失')
  await type.fill('失败')
  await expect(card).toContainText('当前没有匹配项')
  await expect(card).toContainText('物理+化学+地理')
  expect(calls.map(c => c.enrollType)).toEqual([undefined, undefined, '失败'])
  await type.clear()
  const only985 = page.locator('.pref-card .el-checkbox').filter({ hasText: '985' })
  await only985.click()
  await expect.poll(() => calls.at(-1).is985).toBe(1)
  await expect(card).toContainText('推荐结果')
  await only985.click()
  await expect.poll(() => calls.at(-1).is985).toBeUndefined()
})

async function setupRankingCoverage(page, profile) {
  const calls = []
  const empty = { items: [], count: 0 }
  const coverage = [{ ...scope, dataset: 'ranking' }]
  for (const province of ['广东', '江苏', '上海']) {
    coverage.push({ province, examYear: 2025, category: '体育类', dataset: 'plan' })
    for (const category of province === '上海' ? ['综合'] : ['历史类', '物理类']) {
      coverage.push({ province, examYear: 2025, category, dataset: 'ranking',
        rankingMinScore: province === '江苏' && category === '物理类' ? 463 : 100 })
    }
  }
  await setup(page, {
    '/user/profile': profile,
    '/data/coverage': coverage,
    '/recommend/recommendation': req => {
      const data = req.postDataJSON()
      calls.push(data)
      return { candidate: { ...candidate, ...data }, layers: { chong: empty, wen: empty, bao: empty } }
    }
  })
  await page.goto('/recommend')
  return calls
}

test('切年切省保留兼容的普通科类并清空旧位次，不自动选择排在首位的体育类', async ({ page }) => {
  const calls = await setupRankingCoverage(page, { ...scope, score: 550, rankNo: 30000 })
  const result = page.locator('.result-card')
  await expect(result).toContainText('广东 2026 物理类')
  await select(page, field(page, '参考年份'), '2025 年')
  await expect(result).toContainText('广东 2025 物理类')
  await expect(field(page, '位次').locator('input')).toHaveValue('')
  await select(page, field(page, '考生省份'), '江苏')
  await expect(result).toContainText('江苏 2025 物理类')
  await select(page, field(page, '科类'), '历史类')
  await expect(result).toContainText('江苏 2025 历史类')
  await select(page, field(page, '考生省份'), '广东')
  await expect(result).toContainText('广东 2025 历史类')
  await select(page, field(page, '考生省份'), '上海')
  await expect(result).toContainText('上海 2025 综合')
  expect(calls.map(c => c.category)).toEqual(['物理类', '物理类', '物理类', '历史类', '历史类', '综合'])
  expect(calls.slice(1).every(c => c.rank == null && c.score === 550)).toBe(true)
})

test('手选无一分一段表的体育类时暂停推荐，填写实际位次后可生成', async ({ page }) => {
  const calls = await setupRankingCoverage(page, { ...scope, examYear: 2025, score: 550, rankNo: 30000 })
  await expect(page.locator('.result-card')).toContainText('广东 2025 物理类')
  await select(page, field(page, '科类'), '体育类')
  await expect(field(page, '科类')).toContainText('体育类')
  await expect(page.getByText(/暂无一分一段表.*实际位次/)).toBeVisible()
  const generate = page.getByRole('button', { name: '生成推荐' })
  await expect(generate).toBeDisabled()
  expect(calls).toHaveLength(1)
  const rank = field(page, '位次').locator('input')
  await rank.fill('1234')
  await rank.blur()
  await generate.click()
  await expect(page.locator('.result-card')).toContainText('1234 位')
  expect(calls).toHaveLength(2)
  expect(calls[1]).toMatchObject({ category: '体育类', rank: 1234 })
})

test('低于一分一段最低收录分数时不发推荐请求，达到下限即可生成', async ({ page }) => {
  const calls = await setupRankingCoverage(page, { province: '江苏', examYear: 2025, category: '物理类', score: 450 })
  await expect(page.getByText(/最低收录.*463.*实际位次/)).toBeVisible()
  const generate = page.getByRole('button', { name: '生成推荐' })
  await expect(generate).toBeDisabled()
  expect(calls).toEqual([])
  const score = field(page, '分数').locator('input')
  await score.fill('463')
  await score.blur()
  await generate.click()
  await expect(page.locator('.result-card')).toContainText('463 分')
  expect(calls).toHaveLength(1)
  expect(calls[0]).toMatchObject({ province: '江苏', category: '物理类', score: 463 })
})

test('推荐页快速切省时，迟到的科类响应不能覆盖新省份的科类和结果', async ({ page }) => {
  let release
  const delayed = new Promise(resolve => { release = resolve })
  const fromBeijing = url => url.includes('/data/score/filters') && new URL(url).searchParams.get('province') === '北京'
  const calls = []
  await setup(page, {
    '/data/score/filters': async (req, q) => {
      if (fromBeijing(req.url())) await delayed
      return { ...filters, categories: options(q.get('province') === '北京' ? '综合' : '物理类') }
    },
    '/recommend/recommendation': req => {
      const body = req.postDataJSON()
      calls.push([body.province, body.category])
      return { candidate: { ...candidate, ...body }, layers: { chong: { items: [] }, wen: { items: [] }, bao: { items: [] } } }
    }
  })
  await page.goto('/recommend')
  const card = page.locator('.result-card')
  await expect(card).toContainText('广东')
  const started = page.waitForRequest(req => fromBeijing(req.url()))
  await select(page, field(page, '考生省份'), '北京')
  await started
  await select(page, field(page, '考生省份'), '江苏')
  await expect(card).toContainText('江苏')
  const finished = page.waitForResponse(resp => fromBeijing(resp.url()))
  release()
  await (await finished).finished()
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
  await expect(field(page, '科类')).toContainText('物理类')
  await expect(card).toContainText('江苏')
  expect(calls).toEqual([['广东', '物理类'], ['江苏', '物理类']])
})

test('保存修改后才确认提交，返回成绩与表单一致', async ({ page }) => {
  const calls = []
  let saved = { ...draft }
  await setup(page, {
    '/recommend/plan/101': req => {
      if (req.method() === 'PUT') {
        calls.push('save')
        saved = { ...saved, ...req.postDataJSON(), rankNo: 181455 }
      }
      return saved
    },
    '/data/ranking/score-to-rank': { cumulativeCount: 181455 },
    '/recommend/plan/101/submit': () => {
      calls.push('submit')
      return { ...saved, status: 'CONFIRMED' }
    }
  })
  await page.goto('/volunteer')
  const score = field(page, '分数').locator('input')
  await expect(score).toHaveValue('600')
  await score.fill('500')
  await page.locator('.form-actions').getByText('确认提交').click()
  await page.locator('.el-message-box').getByRole('button', { name: '确认提交' }).click()
  await expect(score).toBeDisabled()
  expect(calls).toEqual(['save', 'submit'])
  expect(saved.score).toBe(500)
  await expect(field(page, '位次').locator('input')).toHaveValue('181455')
})

test('AI 体检延迟返回不覆盖新方案', async ({ page }) => {
  const delayed = Promise.withResolvers()
  const started = Promise.withResolvers()
  const other = { ...draft, id: 102, planId: 102, name: '方案乙' }
  await setup(page, {
    '/recommend/plan': [draft, other],
    '/recommend/plan/101/assessment': draft,
    '/recommend/plan/102/assessment': other,
    '/recommend/ai/plan-audit/101': () => { started.resolve(); return delayed.promise },
    '/recommend/ai/plan-audit/102': { summary: '乙的体检' }
  })
  await page.goto('/plans')
  await page.getByText('开始体检').click()
  await started.promise
  await select(page, page.locator('.toolbar').first(), '方案乙（草稿）')
  await expect(page.locator('.desc').first()).toContainText('方案乙')
  await page.getByText('开始体检').click()
  await expect(page.locator('.ai-audit-summary')).toHaveText('乙的体检')
  const response = page.waitForResponse('**/plan-audit/101')
  delayed.resolve({ summary: '甲的体检' })
  await (await response).finished()
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
  await expect(page.locator('.ai-audit-summary')).toHaveText('乙的体检')
})

for (const status of [401, 200]) {
  test('会话过期清空本地状态并保留跳转路径，HTTP ' + status, async ({ page }) => {
    await setup(page, { '/user/profile': { error: { status, json: { code: 401, message: '登录过期' } } } })
    await page.goto('/student')
    await expect(page).toHaveURL(/\/login\?redirect=(%2F|\/)student/)
    expect(await page.evaluate(() => [localStorage.getItem('token'), localStorage.getItem('user')])).toEqual([null, null])
  })
}

test('空科类不保留旧表，恢复可用年份后自动查询', async ({ page }) => {
  await setup(page, {
    '/data/ranking/options': (_, q) => ({ ...filters, categories: q.get('province') === '广东'
      ? options('物理类') : q.get('examYear') === '2026' ? [] : options('综合') }),
    '/data/ranking/page': (_, q) => ({ total: 1, records: [{ score: q.get('province') + q.get('examYear') }] }),
    '/data/ranking/control-lines': [], '/data/ranking/score-to-rank': {}, '/data/ranking/rank-to-score': {}
  }, false)
  await page.goto('/ranking')
  const table = page.locator('.el-table__body-wrapper')
  await expect(table).toContainText('广东2025')
  await select(page, field(page, '年份'), '2026 年')
  await expect(table).toContainText('广东2026')
  await select(page, field(page, '考生省份'), '北京')
  await expect(table).not.toContainText('广东')
  await select(page, field(page, '年份'), '2025 年')
  await expect(table).toContainText('北京2025')
  await expect(field(page, '科类')).toContainText('综合')
})

for (const endpoint of ['score', 'major']) {
  test(endpoint + ' 切换省份保留表格直到查询完成，不沿用无效科类', async ({ page }) => {
    const queries = []
    let release
    const pending = new Promise(resolve => { release = resolve })
    await setup(page, {
      ['/data/' + endpoint + '/filters']: (_, q) => ({ ...filters,
        categories: options(q.get('province') === '广东' ? '物理类' : '综合') }),
      ['/data/' + endpoint + '/page']: async (_, q) => {
        queries.push(Object.fromEntries(q))
        if (q.get('province') === '北京') await pending
        return { records: [{ majorName: q.get('province') + '专业' }], total: 1 }
      }
    }, false)
    await page.goto('/' + endpoint + 's')
    const table = page.locator('.el-table__body-wrapper')
    await expect(table).toContainText('广东专业')
    await select(page, field(page, '考生省份'), '北京')
    await expect.poll(() => queries.at(-1).province).toBe('北京')
    expect(queries.at(-1).category).not.toBe('物理类')
    await expect(table).toContainText('广东专业')
    release()
    await expect(table).toContainText('北京专业')
    await expect(table).not.toContainText('广东专业')
  })
}

test('2026 志愿联想参考 2025 数据，保留实际方案年份', async ({ page }) => {
  let query
  await setup(page, {
    '/recommend/plan/101': draft,
    '/data/major/page': (_, q) => {
      query = Object.fromEntries(q)
      return { records: [{ majorName: '计算机科学与技术' }] }
    }
  })
  await page.goto('/volunteer')
  await page.getByRole('button', { name: '添加志愿' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByText('专业名称', { exact: true }).locator('..').locator('input').fill('计算机')
  await expect.poll(() => query).toMatchObject({ keyword: '计算机', examYear: '2025' })
  await expect(dialog).toContainText('方案年份仍为 2026')
  await expect(field(page, '高考年份').locator('input')).toHaveValue('2026')
})

test('重评前先保存修改，保存失败时不提交', async ({ page }) => {
  const calls = []
  let saved = draft
  await setup(page, {
    '/recommend/plan/101': req => {
      if (req.method() !== 'PUT') return saved
      const { name } = req.postDataJSON()
      calls.push(name)
      if (name === '不能保存') return { error: { json: { code: 1, message: '模拟保存失败' } } }
      saved = { ...saved, name }
      return saved
    },
    '/recommend/plan/101/submit': () => { calls.push('submit'); return saved }
  })
  await page.goto('/volunteer')
  const name = field(page, '方案名称').locator('input')
  await expect(name).toHaveValue('方案甲')
  await name.fill('新名称')
  await page.getByRole('button', { name: '重新评估' }).click()
  await expect.poll(() => saved.name).toBe('新名称')
  await name.fill('不能保存')
  await page.locator('.form-actions').getByText('确认提交').click()
  await page.locator('.el-message-box').getByRole('button', { name: '确认提交' }).click()
  await expect(page.getByText('模拟保存失败')).toBeVisible()
  await expect(name).toBeEnabled()
  expect(calls).toEqual(['新名称', '不能保存'])
})

test('持有失效会话仍能打开登录页', async ({ page }) => {
  await setup(page, { '/user/auth/me': { error: { status: 401, json: { code: 401 } } } })
  await page.goto('/login')
  await expect(page.getByRole('tab', { name: '登录' })).toBeVisible()
  expect(await page.evaluate(() => localStorage.getItem('token'))).toBeNull()
})


test('家长明确选择考生后才生成推荐，切换后携带新档案和考生 ID', async ({ page }) => {
  const requests = []
  const students = [
    { studentUserId: 12, username: '考生甲', profile: { ...scope, score: 600, subjectChoice: '物理+化学+地理' } },
    { studentUserId: 17, username: '考生乙', profile: { ...scope, score: 560, subjectChoice: '物理+化学+政治' } }
  ]
  await setup(page, {
    '/user/parent/students': students,
    '/recommend/recommendation': req => {
      const body = req.postDataJSON()
      requests.push(body)
      const empty = { count: 0, items: [] }
      return { candidate: { ...candidate, ...body }, layers: { chong: empty, wen: empty, bao: empty,
        pending: { count: 1, items: [{ ...item, probability: null, eligibility: 'UNKNOWN', reason: '缺少历史数据' }] } } }
    }
  }, 'PARENT')
  await page.goto('/recommend')
  const children = field(page, '绑定考生')
  await select(page, children, '考生乙')
  await expect(page.locator('.layer-pending')).toContainText('缺少历史数据')
  expect(requests).toHaveLength(1)
  expect(requests[0]).toMatchObject({ studentUserId: 17, score: 560, subjectChoice: '物理+化学+政治' })
  await select(page, children, '考生甲')
  await expect(page.locator('.result-card')).toContainText('600 分')
  expect(requests.at(-1)).toMatchObject({ studentUserId: 12, score: 600, subjectChoice: '物理+化学+地理' })
  await page.getByText('未指定时采用档案', { exact: false }).click()
  await page.getByRole('button', { name: '生成推荐' }).click()
  await expect.poll(() => requests.at(-1).usePreferences).toBe(false)
})

test('考生撤销家长绑定后立即更新列表和邀请码', async ({ page }) => {
  const calls = []
  await setup(page, {
    '/user/profile': { ...scope, inviteCode: 'ABCDEF' },
    '/user/parent/parents': [{ parentUserId: 133, username: '已绑定家长甲', relation: '父亲' }],
    '/user/parent/parents/133': req => { calls.push(req.method()); return 'NEW123' }
  })
  await page.goto('/student')
  await expect(page.locator('.code')).toHaveText('ABCDEF')
  await page.getByRole('button', { name: '撤销绑定' }).click()
  await page.getByRole('button', { name: '确认撤销' }).click()
  await expect(page.locator('.code')).toHaveText('NEW123')
  await expect(page.getByText('已绑定家长甲')).toHaveCount(0)
  expect(calls).toEqual(['DELETE'])
})

test('评估和分享按服务端分档着色，没有概率时不展示虚构均值', async ({ page }) => {
  const details = { ...draft, probabilities: { evaluated: 1, unevaluated: 1, average: 0.75, coveragePercent: 50 },
    items: [{ ...item, bucket: '稳', probability: 0.75 }, { ...item, id: 3, bucket: null, probability: null }] }
  await setup(page, {
    '/recommend/plan/101/assessment': details,
    '/recommend/share/SAMPLE': { ...details, probabilities: { evaluated: 0, unevaluated: 1, average: null, coveragePercent: 0 },
      items: [{ ...item, probability: null, bucket: null }] }
  })
  await page.goto('/plans')
  await expect(page.locator('.desc').first()).toContainText('50%（已评 1，待评 1）')
  await expect(page.locator('.el-progress-bar__inner').first()).toHaveCSS('background-color', 'rgb(230, 162, 60)')
  await expect(page.getByText('至少一个录取', { exact: false })).toHaveCount(0)
  await page.goto('/share/SAMPLE')
  await expect(page.locator('.desc')).toContainText('待评估')
  await expect(page.locator('.desc')).not.toContainText('0.0%')
})

test('已有方案只允许选择同条件草稿并传递推荐时的成绩与志愿标识', async ({ page }) => {
  let payload
  const other = { ...draft, id: 102, name: '方案乙', score: 590, rankNo: 40000 }
  const empty = { count: 0, items: [] }
  await setup(page, {
    '/recommend/plan': [other, draft],
    '/recommend/recommendation': { candidate, layers: { chong: empty, wen: empty, bao: { count: 1, items: [item] } } },
    '/recommend/plan/101/item': req => { payload = req.postDataJSON(); return draft }
  })
  await page.goto('/recommend')
  await page.getByRole('button', { name: '加入志愿表' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: '确认加入' }).click()
  await expect(page.getByText('请选择匹配的草稿或填写新方案名称')).toBeVisible()
  await dialog.locator('.el-select__wrapper').click()
  await expect(page.locator('.el-select-dropdown__item:visible').filter({ hasText: '方案乙' })).toHaveClass(/is-disabled/)
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '方案甲' }).click()
  await dialog.getByRole('button', { name: '确认加入' }).click()
  await expect.poll(() => payload).toMatchObject({ majorGroup: '201', majorCode: '03',
    expectedPlan: { ...scope, rankNo: 30000, score: 600 } })
})

test('专业列表限制翻页，进入详情保留省份、年份、科类、批次和选科要求', async ({ page }) => {
  let params
  await setup(page, {
    '/data/major/filters': { ...filters, batches: options('本科批'), subjectRequirements: options('首选物理') },
    '/data/major/page': { total: 12345, records: [{ majorName: '计算机' }] },
    '/data/major/plans': (_, q) => { params = Object.fromEntries(q); return { total: 0, records: [] } }
  }, false)
  await page.goto('/majors')
  await expect(page.getByText('仅展示前 200 页', { exact: false })).toBeVisible()
  await expect(page.locator('.el-pager li').last()).toHaveText('200')
  await select(page, field(page, '批次'), '本科批')
  await select(page, field(page, '选科要求'), '首选物理')
  await page.getByRole('button', { name: '查询', exact: true }).click()
  await page.getByRole('button', { name: '招生明细' }).click()
  await expect.poll(() => params).toMatchObject({ majorName: '计算机', province: '广东', category: '物理类',
    examYear: '2025', batch: '本科批', subjectRequirement: '首选物理' })
  await page.getByText('← 返回').click()
  await expect(field(page, '选科要求')).toContainText('首选物理')
})


test('按覆盖表推荐最近招生年份，选校后仅联想该校计划并保留方向信息', async ({ page }) => {
  let query
  let payload
  const plan = { schoolName: '联动大学', schoolCode: '001', majorCode: 'A1', majorName: '计算机',
    majorGroup: '207', majorNote: '软件方向', enrollType: '普通类', subjectRequirement: '首选物理', batch: '本科批' }
  await setup(page, {
    '/data/coverage': [{ ...scope, dataset: 'ranking' }, { ...scope, dataset: 'plan', examYear: 2024 }],
    '/recommend/plan/101': draft,
    '/data/university/page': { records: [{ schoolName: '联动大学' }] },
    '/data/major/plans': (_, q) => {
      query = Object.fromEntries(q)
      return { records: [plan] }
    },
    '/recommend/plan/101/item': req => { payload = req.postDataJSON(); return draft }
  })
  await page.goto('/volunteer')
  await page.getByRole('button', { name: '添加志愿' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog).toContainText('专业联想参考 2024 年')
  await dialog.getByText('院校名称', { exact: true }).locator('..').locator('input').fill('联动')
  await page.locator('.el-select-dropdown__item:visible').getByText('联动大学').click()
  await dialog.getByText('专业名称', { exact: true }).locator('..').locator('input').fill('计算机')
  await expect.poll(() => query).toMatchObject({ schoolName: '联动大学', majorKeyword: '计算机', examYear: '2024' })
  await page.locator('.el-select-dropdown__item:visible').getByText(/软件方向/).click()
  await expect(dialog.getByLabel('专业代码')).toHaveValue('A1')
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect.poll(() => payload).toMatchObject(plan)
})

test('重排请求未完成时不能切换方案，完成后可安全切换并复制已确认方案', async ({ page }) => {
  const started = Promise.withResolvers()
  const finish = Promise.withResolvers()
  const first = { ...draft, items: [item, { ...item, id: 3, schoolName: '另一所大学' }] }
  const second = { ...draft, id: 102, name: '模拟乙', status: 'CONFIRMED', items: [{ ...item, schoolName: '独立大学' }] }
  const copy = { ...second, id: 103, name: '模拟乙（副本）', status: 'DRAFT' }
  const plans = [first, second]
  await setup(page, {
    '/recommend/plan': () => plans,
    '/recommend/plan/101': first,
    '/recommend/plan/102': second,
    '/recommend/plan/101/sort': req => {
      started.resolve(req.postDataJSON())
      return finish.promise
    },
    '/recommend/plan/102/duplicate': () => { plans.push(copy); return copy }
  })
  await page.goto('/volunteer')
  await page.getByText('下移').first().click()
  expect(await started.promise).toEqual({ itemIds: [3, 2] })
  await page.locator('.plan-item').last().dispatchEvent('click')
  await expect(field(page, '方案名称').locator('input')).toHaveValue('方案甲')
  finish.resolve({ ...first, items: [...first.items].reverse() })
  await expect(page.locator('.vol-school').first()).toContainText('另一所大学')
  await page.getByText('模拟乙', { exact: true }).click()
  await expect(page.locator('.vol-school')).toHaveText(['独立大学'])
  await expect(page.getByRole('button', { name: '重新评估' })).toBeDisabled()
  await page.getByRole('button', { name: '复制为新草稿' }).click()
  await expect(field(page, '方案名称').locator('input')).toHaveValue('模拟乙（副本）')
  await expect(page.getByRole('button', { name: '重新评估' })).toBeEnabled()
})

test('趋势图标注部分覆盖和计划缺失，参数提交校验并保留配置版本', async ({ page }) => {
  let updated
  const configs = [
    { configKey: 'probability.threshold.bao', configValue: '0.7', version: 'v1' },
    { configKey: 'probability.threshold.wen', configValue: '0.85', version: 'v1' }
  ]
  await setup(page, {
    '/data/admin/stats': {}, '/data/admin/import/status': {}, '/user/admin/users/stats': {},
    '/user/admin/users': { records: [], total: 0 }, '/data/admin/trend/options': filters,
    '/data/admin/configs': req => {
      if (req.method() === 'PUT') updated = req.postDataJSON()
      return configs
    },
    '/data/admin/trend': { years: [{ examYear: 2026, planTotal: null, scoreStatus: 'PARTIAL', recordCount: 145,
      schoolCount: 1, scoreNote: '只收录一所学校', avgScore: null }] }
  }, 'ADMIN')
  await page.goto('/admin')
  await expect(page.getByText('部分覆盖 · 只收录一所学校')).toBeVisible()
  await expect(page.getByText('缺失', { exact: true })).toBeVisible()
  await page.getByRole('tab', { name: '参数配置' }).click()
  await page.getByText('保存全部配置').click()
  await expect(page.getByText('稳妥阈值必须大于 0 且小于保底阈值')).toBeVisible()
  expect(updated).toBeUndefined()
  const wen = page.locator('.el-input-number input:visible').last()
  await wen.fill('0.35')
  await wen.blur()
  await page.getByText('保存全部配置').click()
  await expect.poll(() => updated).toEqual([configs[0], { ...configs[1], configValue: '0.35' }])
})


test('超出数据范围的档案保留原年份和位次，手动选择参考年后才生成', async ({ page }) => {
  const calls = []
  const empty = { count: 0, items: [] }
  await setup(page, {
    '/user/profile': { ...scope, examYear: 2028, score: 612, rankNo: 20432 },
    '/data/coverage': [{ ...scope, dataset: 'ranking' }, { ...scope, dataset: 'plan', examYear: 2025 }],
    '/recommend/recommendation': req => {
      const data = req.postDataJSON()
      calls.push(data)
      return { candidate: { ...candidate, ...data }, layers: { chong: empty, wen: empty, bao: empty } }
    }
  })
  await page.goto('/recommend')
  await expect(page.getByText(/当前没有 2028 年数据/)).toBeVisible()
  await expect(field(page, '参考年份')).toContainText('2028 年')
  await expect(field(page, '位次').locator('input')).toHaveValue('20432')
  await page.getByRole('button', { name: '生成推荐' }).click()
  await expect(page.getByText('该年份没有数据，请先手动选择参考年份')).toBeVisible()
  expect(calls).toEqual([])
  await select(page, field(page, '参考年份'), '2026 年')
  await expect.poll(() => calls.length).toBe(1)
  expect(calls[0]).toMatchObject({ examYear: 2026, score: 612 })
  expect(calls[0].rank).toBeUndefined()
})
