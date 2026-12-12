// 页面 HTTP 错误扫描：用 Edge headless + CDP 收集每个页面的 4xx/5xx 资源与加载失败请求。
// 用法：node scripts/ui_http_scan.mjs
import { spawn } from 'node:child_process'
import { ADMIN, STUDENT } from './demo_auth.mjs'

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const WEB = 'http://127.0.0.1:5173'
const API = 'http://127.0.0.1:8080'
const DEBUG_PORT = 9223
const PROFILE = (process.env.TEMP || '.') + '\\dsh-edge-scan-profile'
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
    this.events = []
    this.ws.onmessage = (ev) => {
      const msg = JSON.parse(ev.data)
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id)
        this.pending.delete(msg.id)
        if (msg.error) reject(new Error(JSON.stringify(msg.error)))
        else resolve(msg.result)
      } else if (msg.method) {
        this.events.push(msg)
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
  const stu = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(STUDENT)
  })
  const admin = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(ADMIN)
  })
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
  await cdp.send('Network.enable')
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false })

  await cdp.send('Page.navigate', { url: `${WEB}/login` })
  await sleep(1500)
  const stuUser = stu.data.user
  await cdp.send('Runtime.evaluate', {
    expression: `localStorage.setItem('token', ${JSON.stringify(stu.data.token)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(stuUser))}); 'ok'`
  })

  const pages = [
    ['student', '/student'], ['universities', '/universities'], ['university-detail', '/universities/108'],
    ['majors', '/majors'], ['scores', '/scores'], ['ranking', '/ranking'],
    ['volunteer', '/volunteer'], ['recommend', '/recommend'], ['plans', '/plans']
  ]
  const report = []
  for (const [name, path] of pages) {
    cdp.events = []
    await cdp.send('Page.navigate', { url: WEB + path })
    await sleep(3500)
    const bad = cdp.events
      .filter((e) => e.method === 'Network.responseReceived' && e.params.response.status >= 400)
      .map((e) => ({ status: e.params.response.status, url: e.params.response.url, type: e.params.type }))
    const failed = cdp.events
      .filter((e) => e.method === 'Network.loadingFailed')
      .map((e) => ({ error: e.params.errorText, type: e.params.type }))
    report.push({ page: name, path, bad, failed })
  }

  // 管理后台（切换管理员登录态）
  await cdp.send('Runtime.evaluate', {
    expression: `localStorage.setItem('token', ${JSON.stringify(admin.data.token)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(admin.data.user))}); 'ok'`
  })
  cdp.events = []
  await cdp.send('Page.navigate', { url: `${WEB}/admin` })
  await sleep(6000)
  {
    const bad = cdp.events
      .filter((e) => e.method === 'Network.responseReceived' && e.params.response.status >= 400)
      .map((e) => ({ status: e.params.response.status, url: e.params.response.url, type: e.params.type }))
    const failed = cdp.events
      .filter((e) => e.method === 'Network.loadingFailed')
      .map((e) => ({ error: e.params.errorText, type: e.params.type }))
    report.push({ page: 'admin', path: '/admin', bad, failed })
  }

  try { cdp.ws.close() } catch (e) {}
  try { edge.kill() } catch (e) {}

  const problems = report.filter((r) => r.bad.length || r.failed.length)
  console.log(JSON.stringify({ problems, report }, null, 2))
  if (problems.length) process.exitCode = 1
}

main().catch((e) => { console.error('scan failed:', e); process.exit(1) })
