// 前端页面冒烟测试：用 Edge headless + CDP 验证 4 个模块3/4 页面真实渲染。
// 用法：node scripts/ui_smoke.mjs
// 前置：前端 dev server (5173)、网关 (8080) 已启动；演示账号见 demo_auth.mjs。
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { ADMIN, STUDENT, PARENT } from './demo_auth.mjs'

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const WEB = 'http://127.0.0.1:5173'
const API = 'http://127.0.0.1:8080'
const DEBUG_PORT = 9222
const OUT_DIR = path.resolve('.workbuddy/tmp/ui')
const PROFILE = path.join(process.env.TEMP || '.', 'dsh-edge-profile')

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function fetchJson(url, opts) {
  const resp = await fetch(url, opts)
  if (!resp.ok) throw new Error(`${url} -> ${resp.status}`)
  return resp.json()
}

class Cdp {
  constructor(wsUrl) {
    this.ws = new WebSocket(wsUrl)
    this.seq = 0
    this.pending = new Map()
    this.ws.onmessage = (ev) => {
      const msg = JSON.parse(ev.data)
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id)
        this.pending.delete(msg.id)
        if (msg.error) reject(new Error(JSON.stringify(msg.error)))
        else resolve(msg.result)
      }
    }
  }

  open() {
    return new Promise((resolve, reject) => {
      this.ws.onopen = resolve
      this.ws.onerror = () => reject(new Error('CDP WebSocket 连接失败'))
    })
  }

  send(method, params = {}) {
    const id = ++this.seq
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject })
      this.ws.send(JSON.stringify({ id, method, params }))
    })
  }
}

async function evalJs(cdp, expression) {
  const r = await cdp.send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true })
  return r.result ? r.result.value : undefined
}

async function waitReady(cdp) {
  for (let i = 0; i < 80; i++) {
    const st = await evalJs(cdp, 'document.readyState')
    if (st === 'complete') return
    await sleep(250)
  }
}

async function waitDebugPort() {
  for (let i = 0; i < 120; i++) {
    try {
      const v = await fetchJson(`http://127.0.0.1:${DEBUG_PORT}/json/version`)
      if (v.webSocketDebuggerUrl) return v
    } catch (e) { /* retry */ }
    await sleep(250)
  }
  throw new Error('Edge 调试端口未就绪')
}

async function main() {
  fs.mkdirSync(OUT_DIR, { recursive: true })

  // 1. 登录，拿 token / user（页面路由守卫依赖 localStorage 中的 token+user）
  const login = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(STUDENT)
  })
  if (login.code !== 0) throw new Error('登录失败: ' + login.message)
  const token = login.data.token
  const user = login.data.user
  const adminLogin = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(ADMIN)
  })
  if (adminLogin.code !== 0) throw new Error('管理员登录失败: ' + adminLogin.message)
  const adminToken = adminLogin.data.token
  const adminUser = adminLogin.data.user
  const parentLogin = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(PARENT)
  })
  if (parentLogin.code !== 0) throw new Error('家长登录失败: ' + parentLogin.message)
  const parentToken = parentLogin.data.token
  const parentUser = parentLogin.data.user

  // 2. 拿一个院校 id 用于详情页
  const univ = await fetchJson(`${API}/api/data/university/page?keyword=${encodeURIComponent('深圳大学')}&size=1`, {
    headers: { Authorization: 'Bearer ' + token }
  })
  if (univ.code !== 0 || !univ.data.records.length) throw new Error('院校查询失败')
  const univId = univ.data.records[0].id
  const authed = { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' }

  // 2.1 为志愿填报页准备一个草稿方案 + 1 个志愿（页面渲染验证用，结束后删除）
  const createdPlan = await fetchJson(`${API}/api/recommend/plan`, {
    method: 'POST',
    headers: authed,
    body: JSON.stringify({ name: 'UI冒烟方案', province: '广东', examYear: 2025, category: '物理类', score: 600 })
  })
  if (createdPlan.code !== 0) throw new Error('创建冒烟方案失败: ' + createdPlan.message)
  const smokePlanId = createdPlan.data.id
  const addedItem = await fetchJson(`${API}/api/recommend/plan/${smokePlanId}/item`, {
    method: 'POST',
    headers: authed,
    body: JSON.stringify({
      schoolName: '深圳大学', majorName: '计算机科学与技术', majorGroup: '（230）', batch: '本科批'
    })
  })
  if (addedItem.code !== 0) throw new Error('添加冒烟志愿失败: ' + addedItem.message)

  // 3. 启动 Edge headless
  for (const p of [9222]) { /* 端口由 Edge 自己监听 */ }
  const edge = spawn(EDGE, [
    '--headless=new', '--disable-gpu', '--hide-scrollbars',
    `--remote-debugging-port=${DEBUG_PORT}`,
    `--user-data-dir=${PROFILE}`,
    '--no-first-run', '--no-default-browser-check',
    'about:blank'
  ], { stdio: 'ignore' })
  const version = await waitDebugPort()

  // 4. 新建页面 target 并连接
  const target = await fetchJson(`http://127.0.0.1:${DEBUG_PORT}/json/new?${encodeURIComponent('about:blank')}`, { method: 'PUT' })
  const cdp = new Cdp(target.webSocketDebuggerUrl)
  await cdp.open()
  await cdp.send('Page.enable')
  await cdp.send('Runtime.enable')
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false })

  // 5. 先到同源登录页写入登录态
  await cdp.send('Page.navigate', { url: `${WEB}/login` })
  await sleep(1500)
  await waitReady(cdp)
  await evalJs(cdp, `localStorage.setItem('token', ${JSON.stringify(token)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(user))}); 'ok'`)

  const routes = [
    { name: 'university-list', url: `${WEB}/universities?keyword=${encodeURIComponent('深圳大学')}`, mustContain: ['院校查询', '院校名称', '深圳大学'] },
    { name: 'university-detail', url: `${WEB}/universities/${univId}`, mustContain: ['学科评估结果', '历年录取数据', '哲学'] },
    { name: 'major-list', url: `${WEB}/majors`, mustContain: ['专业查询', '计算机科学与技术'] },
    { name: 'major-detail', url: `${WEB}/majors/detail?name=${encodeURIComponent('计算机科学与技术')}`, mustContain: ['共', '条招生计划', '广州理工学院'] },
    { name: 'score-search', url: `${WEB}/scores`, mustContain: ['录取数据检索', '最低分', '最低位次', '批次线'] },
    { name: 'ranking', url: `${WEB}/ranking`, mustContain: ['一分一段', '分数查位次', '位次查分数', '批次控制线'] },
    {
      name: 'volunteer',
      url: `${WEB}/volunteer`,
      rowSelector: '.volunteer-item',
      mustContain: ['我的志愿方案', '志愿表', '深圳大学', '冲']
    },
    {
      name: 'recommend',
      url: `${WEB}/recommend`,
      rowSelector: '.rec-item',
      waitMs: 7000,
      mustContain: ['智能志愿推荐', '冲', '稳', '保', '加入志愿表']
    },
    {
      name: 'plans',
      url: `${WEB}/plans`,
      waitMs: 5000,
      mustContain: ['方案评估', '风险等级', '导出 Excel', '方案对比']
    }
  ]

  const results = []
  for (const r of routes) {
    await cdp.send('Page.navigate', { url: r.url })
    await sleep(r.waitMs || 3200)
    await waitReady(cdp)
    const text = await evalJs(cdp, 'document.body.innerText')
    const rowSelector = r.rowSelector || '.el-table__body tbody tr'
    const rows = await evalJs(cdp, `document.querySelectorAll(${JSON.stringify(rowSelector)}).length`)
    const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
    const file = path.join(OUT_DIR, r.name + '.png')
    fs.writeFileSync(file, Buffer.from(shot.data, 'base64'))
    const missing = (r.mustContain || []).filter((s) => !text.includes(s))
    results.push({ name: r.name, url: r.url, rows, missing, ok: missing.length === 0 && rows > 0, screenshot: file })
  }

  // 家长端：方案评估 → 孩子方案（只读）
  await evalJs(cdp, `localStorage.setItem('token', ${JSON.stringify(parentToken)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(parentUser))}); 'ok'`)
  await cdp.send('Page.navigate', { url: `${WEB}/plans` })
  await sleep(5000)
  await waitReady(cdp)
  {
    const text = await evalJs(cdp, 'document.body.innerText')
    const rows = await evalJs(cdp, 'document.querySelectorAll(".el-table__body tbody tr").length')
    const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
    const file = path.join(OUT_DIR, 'plans-parent.png')
    fs.writeFileSync(file, Buffer.from(shot.data, 'base64'))
    const mustContain = ['孩子方案（只读）', '已绑定考生', '查看评估']
    const missing = mustContain.filter((s) => !text.includes(s))
    results.push({ name: 'plans-parent', url: `${WEB}/plans`, rows, missing, ok: missing.length === 0 && rows > 0, screenshot: file })
  }

  // 家长端：志愿填报页提示可查看孩子方案
  await cdp.send('Page.navigate', { url: `${WEB}/volunteer` })
  await sleep(4000)
  await waitReady(cdp)
  {
    const text = await evalJs(cdp, 'document.body.innerText')
    const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
    const file = path.join(OUT_DIR, 'volunteer-parent.png')
    fs.writeFileSync(file, Buffer.from(shot.data, 'base64'))
    const mustContain = ['家长账号', '方案评估', '孩子方案']
    const missing = mustContain.filter((s) => !text.includes(s))
    results.push({ name: 'volunteer-parent', url: `${WEB}/volunteer`, rows: 1, missing, ok: missing.length === 0, screenshot: file })
  }

  // 清理冒烟方案（草稿可删）
  try {
    await fetchJson(`${API}/api/recommend/plan/${smokePlanId}`, { method: 'DELETE', headers: authed })
  } catch (e) {
    console.warn('冒烟方案清理失败:', e.message)
  }

  // 考生菜单不应出现“服务自检”
  {
    const menuText = await evalJs(cdp, 'document.querySelector(".menu")?.innerText || ""')
    results.push({
      name: 'student-menu',
      url: '(menu)',
      rows: 1,
      missing: menuText.includes('服务自检') ? ['服务自检不应出现'] : [],
      ok: !menuText.includes('服务自检'),
      screenshot: ''
    })
  }

  // 管理后台页面（管理员角色）
  await evalJs(cdp, `localStorage.setItem('token', ${JSON.stringify(adminToken)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(adminUser))}); 'ok'`)
  await cdp.send('Page.navigate', { url: `${WEB}/admin` })
  await sleep(7000)
  await waitReady(cdp)
  {
    const text = await evalJs(cdp, 'document.body.innerText')
    const rows = await evalJs(cdp, 'document.querySelectorAll(".el-table__body tbody tr").length')
    const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
    const file = path.join(OUT_DIR, 'admin.png')
    fs.writeFileSync(file, Buffer.from(shot.data, 'base64'))
    const mustContain = ['数据总览', '录取趋势可视化', '用户管理', '参数配置', '数据导入', '热门院校 TOP10']
    const missing = mustContain.filter((s) => !text.includes(s))
    results.push({ name: 'admin', url: `${WEB}/admin`, rows, missing, ok: missing.length === 0, screenshot: file })
  }

  // 管理后台其余页签截图（论文素材）
  const adminTabs = ['users', 'config', 'import']
  for (let i = 1; i <= adminTabs.length; i++) {
    await evalJs(cdp, `(() => { const items = document.querySelectorAll('.el-tabs__item'); if (items[${i}]) items[${i}].click(); return 'ok' })()`)
    await sleep(2000)
    const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
    const file = path.join(OUT_DIR, `admin-${adminTabs[i - 1]}.png`)
    fs.writeFileSync(file, Buffer.from(shot.data, 'base64'))
    const text = await evalJs(cdp, 'document.body.innerText')
    results.push({ name: `admin-${adminTabs[i - 1]}`, url: `${WEB}/admin`, rows: 1, missing: [], ok: text.length > 100, screenshot: file })
  }

  // 6. 清理
  try { cdp.ws.close() } catch (e) {}
  try { edge.kill() } catch (e) {}
  await sleep(500)

  console.log(JSON.stringify({ debugPort: version.Browser, results }, null, 2))
  if (results.some((r) => !r.ok)) process.exitCode = 1
}

main().catch((e) => {
  console.error('UI smoke failed:', e)
  process.exit(1)
})
