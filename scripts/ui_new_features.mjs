// 新功能浏览器验收：方案只读分享页、家庭偏好问卷、方案分享入口、404 兜底
// 用法：node scripts/ui_new_features.mjs
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { STUDENT, PARENT } from './demo_auth.mjs'

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const WEB = 'http://127.0.0.1:5173'
const API = 'http://127.0.0.1:8080'
const DEBUG_PORT = 9226
const OUT_DIR = path.resolve('.workbuddy/tmp/ui')
const PROFILE = (process.env.TEMP || '.') + '\\dsh-edge-new-features'
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function fetchJson(url, opts) {
  const resp = await fetch(url, opts)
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
      this.ws.onerror = () => reject(new Error('CDP 连接失败'))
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
  if (r.exceptionDetails) throw new Error(r.exceptionDetails.text || 'JS 执行异常')
  return r.result ? r.result.value : undefined
}

async function waitPort() {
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
  const login = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(STUDENT)
  })
  if (login.code !== 0) throw new Error('登录失败: ' + login.message)
  const token = login.data.token
  const user = login.data.user
  const authHeader = { Authorization: `Bearer ${token}` }

  let plansResp = await fetchJson(`${API}/api/recommend/plan`, { headers: authHeader })
  if (plansResp.code !== 0) throw new Error('获取方案失败: ' + plansResp.message)
  let plans = plansResp.data || []
  if (plans.length === 0) {
    const created = await fetchJson(`${API}/api/recommend/plan`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...authHeader },
      body: JSON.stringify({ name: '分享演示方案', province: '广东', examYear: 2025, category: '物理类', score: 600 })
    })
    if (created.code !== 0) throw new Error('创建方案失败: ' + created.message)
    await fetchJson(`${API}/api/recommend/plan/${created.data.id}/item`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...authHeader },
      body: JSON.stringify({ schoolName: '华南师范大学', majorName: '计算机科学与技术', batch: '本科批' })
    })
    plans = [{ id: created.data.id, name: '分享演示方案' }]
  }
  const plan = plans[0]
  const shareResp = await fetchJson(`${API}/api/recommend/plan/${plan.id}/share`, {
    method: 'POST', headers: authHeader
  })
  if (shareResp.code !== 0 || !shareResp.data?.shareCode) throw new Error('生成分享码失败: ' + shareResp.message)
  const shareCode = shareResp.data.shareCode

  const edge = spawn(EDGE, [
    '--headless=new', '--disable-gpu', '--hide-scrollbars',
    `--remote-debugging-port=${DEBUG_PORT}`, `--user-data-dir=${PROFILE}`,
    '--no-first-run', '--no-default-browser-check', 'about:blank'
  ], { stdio: 'ignore' })
  await waitPort()
  const target = await fetchJson(`http://127.0.0.1:${DEBUG_PORT}/json/new?${encodeURIComponent('about:blank')}`, { method: 'PUT' })
  const cdp = new Cdp(target.webSocketDebuggerUrl)
  await cdp.open()
  await cdp.send('Page.enable')
  await cdp.send('Runtime.enable')
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false })

  const results = {}

  // 1. 公开分享页（不注入 token）
  await cdp.send('Page.navigate', { url: `${WEB}/share/${shareCode}` })
  await sleep(4500)
  const shareText = await evalJs(cdp, 'document.body.innerText')
  const shareShot = await cdp.send('Page.captureScreenshot', { format: 'png' })
  const shareFile = path.join(OUT_DIR, 'share-page.png')
  fs.writeFileSync(shareFile, Buffer.from(shareShot.data, 'base64'))
  results.sharePage = {
    ok: shareText.includes('只读分享') && shareText.includes(plan.name) && shareText.includes('志愿'),
    text: shareText.slice(0, 120),
    screenshot: shareFile
  }

  // 注入登录态，访问学生档案页
  await evalJs(cdp, `localStorage.setItem('token', ${JSON.stringify(token)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(user))}); 'ok'`)
  await cdp.send('Page.navigate', { url: `${WEB}/student` })
  await sleep(4000)
  const studentText = await evalJs(cdp, 'document.body.innerText')
  const studentShot = await cdp.send('Page.captureScreenshot', { format: 'png' })
  const studentFile = path.join(OUT_DIR, 'student-preferences.png')
  fs.writeFileSync(studentFile, Buffer.from(studentShot.data, 'base64'))
  results.studentPreferences = {
    ok: studentText.includes('家庭偏好问卷') && studentText.includes('意向省份') && studentText.includes('修改密码'),
    screenshot: studentFile
  }

  // 2. 专业查询 / 录取检索首屏数据耗时（页面渲染到表格出现数据）
  const pageTiming = {}
  for (const [name, pagePath] of [['majors', '/majors'], ['scores', '/scores']]) {
    const started = Date.now()
    await cdp.send('Page.navigate', { url: `${WEB}${pagePath}` })
    let rows = 0
    for (let i = 0; i < 60; i++) {
      await sleep(150)
      rows = await evalJs(cdp, 'document.querySelectorAll(".el-table__body tbody tr").length')
      if (rows > 0) break
    }
    pageTiming[name] = { rows, ms: Date.now() - started }
  }
  results.pageTiming = {
    ok: pageTiming.majors.rows > 0 && pageTiming.scores.rows > 0,
    majors: pageTiming.majors,
    scores: pageTiming.scores
  }

  // 3. 方案评估页分享入口
  await cdp.send('Page.navigate', { url: `${WEB}/plans` })
  await sleep(4500)
  const planText = await evalJs(cdp, 'document.body.innerText')
  const opened = await evalJs(cdp, `(() => {
    const btn = [...document.querySelectorAll('button')].find(b => b.offsetParent !== null && b.innerText.includes('分享方案'))
    if (!btn) return false
    btn.click()
    return true
  })()`)
  await sleep(1200)
  const dialogText = await evalJs(cdp, 'document.body.innerText')
  const planShot = await cdp.send('Page.captureScreenshot', { format: 'png' })
  const planFile = path.join(OUT_DIR, 'plans-share.png')
  fs.writeFileSync(planFile, Buffer.from(planShot.data, 'base64'))
  results.planShare = {
    ok: planText.includes('分享方案') && planText.includes('导出 PDF') && opened
        && dialogText.includes('方案只读分享') && dialogText.includes('分享码'),
    screenshot: planFile
  }

  // 2.1 方案评估页实际点击“导出 PDF”，浏览器下载 .pdf
  await evalJs(cdp, `(() => {
    const btn = [...document.querySelectorAll('.el-dialog button')].find(b => b.offsetParent !== null && b.innerText.includes('关闭'))
    if (btn) btn.click()
    return true
  })()`)
  await sleep(500)
  const downloadDir = path.resolve('.workbuddy/tmp/downloads')
  fs.rmSync(downloadDir, { recursive: true, force: true })
  fs.mkdirSync(downloadDir, { recursive: true })
  let downloadConfigured = false
  try {
    await cdp.send('Browser.setDownloadBehavior', { behavior: 'allow', downloadPath: downloadDir, eventsEnabled: true })
    downloadConfigured = true
  } catch (e) {
    try {
      await cdp.send('Page.setDownloadBehavior', { behavior: 'allow', downloadPath: downloadDir })
      downloadConfigured = true
    } catch (e2) { /* ignore */ }
  }
  await evalJs(cdp, `(() => {
    const btn = [...document.querySelectorAll('button')].find(b => b.offsetParent !== null && b.innerText.includes('导出 PDF'))
    if (!btn) return false
    btn.click()
    return true
  })()`)
  await sleep(3500)
  const downloaded = fs.existsSync(downloadDir) ? fs.readdirSync(downloadDir) : []
  const pdfName = downloaded.find((name) => name.toLowerCase().endsWith('.pdf'))
  const pdfBytes = pdfName ? fs.readFileSync(path.join(downloadDir, pdfName)) : Buffer.alloc(0)
  results.pdfDownload = {
    ok: downloadConfigured && !!pdfName && pdfBytes.subarray(0, 5).toString() === '%PDF-' && pdfBytes.length > 10000,
    file: pdfName || '',
    bytes: pdfBytes.length,
    header: pdfBytes.subarray(0, 5).toString()
  }

  // 3. 未知路径 404 兜底
  await cdp.send('Page.navigate', { url: `${WEB}/definitely-not-a-page-xyz` })
  await sleep(2500)
  const pathname = await evalJs(cdp, 'window.location.pathname')
  results.notFound = { ok: pathname === '/student', pathname }

  // 4. 家长进入智能推荐：自动读取绑定孩子档案并自动生成推荐（无需手动点）
  const parentLogin = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(PARENT)
  })
  if (parentLogin.code === 0) {
    await evalJs(cdp, `localStorage.setItem('token', ${JSON.stringify(parentLogin.data.token)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(parentLogin.data.user))}); 'ok'`)
    await cdp.send('Page.navigate', { url: `${WEB}/recommend` })
    await sleep(9000)
    const parentRows = await evalJs(cdp, 'document.querySelectorAll(".rec-item").length')
    const parentText = await evalJs(cdp, 'document.body.innerText')
    const parentShot = await cdp.send('Page.captureScreenshot', { format: 'png' })
    const parentFile = path.join(OUT_DIR, 'parent-recommend.png')
    fs.writeFileSync(parentFile, Buffer.from(parentShot.data, 'base64'))
    results.parentRecommend = {
      ok: parentRows > 0 && parentText.includes('推荐结果'),
      rows: parentRows,
      screenshot: parentFile
    }
  } else {
    results.parentRecommend = { ok: false, reason: 'parent login failed' }
  }

  try { cdp.ws.close() } catch (e) {}
  try { edge.kill() } catch (e) {}

  // 清理分享码
  await fetchJson(`${API}/api/recommend/plan/${plan.id}/share`, { method: 'DELETE', headers: authHeader })
  console.log(JSON.stringify(results, null, 2))
  if (Object.values(results).some((r) => !r.ok)) process.exitCode = 1
}

main().catch((e) => { console.error('新功能 UI 验收失败:', e); process.exit(1) })
