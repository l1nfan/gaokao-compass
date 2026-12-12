// 游客免登录浏览验收：
// 1) 公共数据可看；2) 我的档案游客占位；3) 智能推荐可生成但不能加入志愿（弹登录框，取消不跳转、去登录才跳转）；
// 4) 志愿填报/方案评估页面可显示，操作时弹出登录框；5) 登录后回跳。
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { STUDENT } from './demo_auth.mjs'

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const WEB = 'http://127.0.0.1:5173'
const API = 'http://127.0.0.1:8080'
const DEBUG_PORT = 9228
const OUT_DIR = path.resolve('.workbuddy/tmp/ui')
const PROFILE = (process.env.TEMP || '.') + '\\dsh-edge-guest'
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

async function waitRows(cdp, timeoutMs = 8000, selector = '.el-table__body tbody tr') {
  const started = Date.now()
  while (Date.now() - started < timeoutMs) {
    const rows = await evalJs(cdp, `document.querySelectorAll(${JSON.stringify(selector)}).length`)
    if (rows > 0) return rows
    await sleep(150)
  }
  return 0
}

async function clickButton(cdp, text) {
  return evalJs(cdp, `(() => {
    const btn = [...document.querySelectorAll('button')].find(b => b.offsetParent !== null && b.innerText.trim() === ${JSON.stringify(text)})
    if (!btn) return false
    btn.click()
    return true
  })()`)
}

async function clickMessageBoxButton(cdp, text) {
  return evalJs(cdp, `(() => {
    const box = document.querySelector('.el-message-box')
    if (!box) return false
    const btn = [...box.querySelectorAll('button')].find(b => b.innerText.trim() === ${JSON.stringify(text)})
    if (!btn) return false
    btn.click()
    return true
  })()`)
}

async function screenshot(cdp, name) {
  const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
  const file = path.join(OUT_DIR, name)
  fs.writeFileSync(file, Buffer.from(shot.data, 'base64'))
  return file
}

async function main() {
  fs.mkdirSync(OUT_DIR, { recursive: true })
  fs.rmSync(PROFILE, { recursive: true, force: true }) // 确保无上一轮登录态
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

  // 1. 游客访问根路径 -> 院校查询
  await cdp.send('Page.navigate', { url: `${WEB}/` })
  await sleep(3200)
  const homeRows = await waitRows(cdp)
  const homePath = await evalJs(cdp, 'window.location.pathname')
  const homeText = await evalJs(cdp, 'document.body.innerText')
  results.guestHome = {
    ok: homePath === '/universities' && homeRows > 0 && homeText.includes('游客')
        && homeText.includes('登录') && homeText.includes('注册'),
    path: homePath,
    rows: homeRows,
    screenshot: await screenshot(cdp, 'guest-home.png')
  }

  // 2. 我的档案游客占位
  await cdp.send('Page.navigate', { url: `${WEB}/student` })
  await sleep(2200)
  const studentText = await evalJs(cdp, 'document.body.innerText')
  results.guestProfile = {
    ok: studentText.includes('游客登录') && studentText.includes('注册新账号')
        && !studentText.includes('保存档案'),
    screenshot: await screenshot(cdp, 'guest-profile.png')
  }

  // 3. 顶部注册按钮 -> 注册 tab
  const registerClick = await clickButton(cdp, '注册')
  await sleep(1000)
  const registerPath = await evalJs(cdp, 'window.location.pathname + window.location.search')
  const activeTab = await evalJs(cdp, 'document.querySelector(".el-tabs__item.is-active")?.innerText || ""')
  results.registerTab = {
    ok: registerClick && registerPath.startsWith('/login') && registerPath.includes('tab=register')
        && activeTab.includes('注册'),
    path: registerPath,
    activeTab
  }

  // 4. 志愿填报页面可直接打开；点击“创建方案”弹出登录框，取消不跳转
  await cdp.send('Page.navigate', { url: `${WEB}/volunteer` })
  await sleep(2500)
  const volunteerText = await evalJs(cdp, 'document.body.innerText')
  const createClicked = await clickButton(cdp, '创建方案')
  await sleep(800)
  const saveDialog = await evalJs(cdp, 'document.querySelector(".el-message-box")?.innerText || ""')
  await clickMessageBoxButton(cdp, '取消')
  await sleep(500)
  const afterCancelPath = await evalJs(cdp, 'window.location.pathname')
  results.volunteerGuest = {
    ok: volunteerText.includes('游客浏览') && volunteerText.includes('我的志愿方案')
        && createClicked && saveDialog.includes('需要登录') && saveDialog.includes('取消') && saveDialog.includes('去登录')
        && afterCancelPath === '/volunteer',
    afterCancelPath,
    screenshot: await screenshot(cdp, 'guest-volunteer.png')
  }

  // 5. 智能推荐可生成（游客默认条件），加入志愿表弹出登录框
  await cdp.send('Page.navigate', { url: `${WEB}/recommend` })
  await sleep(3200)
  const recommendText = await evalJs(cdp, 'document.body.innerText')
  const defaultEmpty = await evalJs(cdp, `(() => {
    const inputs = [...document.querySelectorAll('.el-input-number input')]
    return inputs.length >= 2 && inputs[0].value === '' && inputs[1].value === ''
      && document.body.innerText.includes('本科批') && document.body.innerText.includes('不限')
  })()`)
  const inputFilled = await evalJs(cdp, `(() => {
    const inputs = [...document.querySelectorAll('.el-input-number input')]
    if (inputs.length < 2) return false
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set
    const set = (el, value) => {
      setter.call(el, value)
      el.dispatchEvent(new Event('input', { bubbles: true }))
      el.dispatchEvent(new Event('change', { bubbles: true }))
    }
    set(inputs[0], '600')
    set(inputs[1], '26988')
    return true
  })()`)
  await sleep(300)
  const generateClicked = await clickButton(cdp, '生成推荐')
  await sleep(4500)
  const recRows = await evalJs(cdp, 'document.querySelectorAll(".rec-item").length')
  const recommendHasDefaults = recommendText.includes('广东') && recommendText.includes('物理类')
  const addClicked = await clickButton(cdp, '加入志愿表')
  await sleep(700)
  const addDialog = await evalJs(cdp, 'document.querySelector(".el-message-box")?.innerText || ""')
  await clickMessageBoxButton(cdp, '取消')
  await sleep(500)
  const afterAddCancelPath = await evalJs(cdp, 'window.location.pathname')
  results.recommendGuest = {
    ok: defaultEmpty && inputFilled && generateClicked && recRows > 0 && recommendHasDefaults && addClicked
        && addDialog.includes('需要登录') && addDialog.includes('取消') && addDialog.includes('去登录')
        && afterAddCancelPath === '/recommend',
    recRows,
    defaultEmpty,
    afterAddCancelPath,
    screenshot: await screenshot(cdp, 'guest-recommend.png')
  }

  // 6. 方案评估页面可显示；点击刷新弹出登录框；取消留在页面，再确认“去登录”才跳转
  await cdp.send('Page.navigate', { url: `${WEB}/plans` })
  await sleep(2200)
  const planText = await evalJs(cdp, 'document.body.innerText')
  const planPageShot = await screenshot(cdp, 'guest-plans.png')
  const refreshClicked = await clickButton(cdp, '刷新')
  await sleep(700)
  const planDialog = await evalJs(cdp, 'document.querySelector(".el-message-box")?.innerText || ""')
  await clickMessageBoxButton(cdp, '取消')
  await sleep(500)
  const planAfterCancelPath = await evalJs(cdp, 'window.location.pathname')
  const refreshClickedAgain = await clickButton(cdp, '刷新')
  await sleep(700)
  const gotoLogin = await clickMessageBoxButton(cdp, '去登录')
  await sleep(700)
  const planLoginPath = await evalJs(cdp, 'window.location.pathname + window.location.search')
  results.planGuest = {
    ok: planText.includes('游客浏览') && planText.includes('方案评估')
        && refreshClicked && planDialog.includes('需要登录') && planAfterCancelPath === '/plans'
        && refreshClickedAgain && gotoLogin
        && planLoginPath.startsWith('/login') && planLoginPath.includes('redirect=/plans'),
    afterCancelPath: planAfterCancelPath,
    loginPath: planLoginPath,
    screenshot: planPageShot
  }

  // 7. 登录后回跳受限页面 + 登录后首页
  const login = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(STUDENT)
  })
  if (login.code === 0) {
    await evalJs(cdp, `localStorage.setItem('token', ${JSON.stringify(login.data.token)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(login.data.user))}); 'ok'`)
    await cdp.send('Page.navigate', { url: `${WEB}/volunteer` })
    await sleep(3000)
    const afterLoginPath = await evalJs(cdp, 'window.location.pathname')
    const afterLoginText = await evalJs(cdp, 'document.body.innerText')
    results.loginReturn = {
      ok: afterLoginPath === '/volunteer' && (afterLoginText.includes('志愿') || afterLoginText.includes('方案')),
      path: afterLoginPath
    }
    await cdp.send('Page.navigate', { url: `${WEB}/` })
    await sleep(2200)
    const loggedInHomePath = await evalJs(cdp, 'window.location.pathname')
    results.loggedInHome = { ok: loggedInHomePath === '/student', path: loggedInHomePath }
  } else {
    results.loginReturn = { ok: false, reason: login.message }
  }

  try { cdp.ws.close() } catch (e) {}
  try { edge.kill() } catch (e) {}

  console.log(JSON.stringify(results, null, 2))
  if (Object.values(results).some((r) => !r.ok)) process.exitCode = 1
}

main().catch((e) => { console.error('游客模式 UI 验收失败:', e); process.exit(1) })
