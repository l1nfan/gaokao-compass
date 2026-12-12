// 浏览器端验证本机模拟邮箱注册、找回密码、邮箱回填和新旧密码登录。
// 用法：node scripts/ui_password_reset.mjs
import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import fs from 'node:fs'
import path from 'node:path'

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const WEB = 'http://127.0.0.1:5173'
const API = 'http://127.0.0.1:8080'
const DEBUG_PORT = 9224
const OUT_DIR = path.resolve('.workbuddy/tmp/ui')
const PROFILE = (process.env.TEMP || '.') + '\\dsh-edge-reset-profile'
const EMAIL = `test-${randomUUID().replaceAll('-', '')}@example.invalid`
const OLD_PASSWORD = 'Api123456'
const NEW_PASSWORD = 'Ui123456'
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

const setInput = (placeholderPart) => `(() => {
  const inputs = [...document.querySelectorAll('input')].filter(i => i.offsetParent !== null)
  const el = inputs.find(i => (i.placeholder || '').includes(${JSON.stringify(placeholderPart)}))
  if (!el) return 'NOT_FOUND'
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set
  setter.call(el, '')
  el.dispatchEvent(new Event('input', { bubbles: true }))
  return el.placeholder
})()`

async function typeInto(cdp, placeholderPart, value) {
  const found = await evalJs(cdp, setInput(placeholderPart))
  if (found === 'NOT_FOUND') throw new Error('未找到输入框: ' + placeholderPart)
  await evalJs(cdp, `(() => {
    const inputs = [...document.querySelectorAll('input')].filter(i => i.offsetParent !== null)
    const el = inputs.find(i => (i.placeholder || '').includes(${JSON.stringify(placeholderPart)}))
    const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set
    setter.call(el, ${JSON.stringify(value)})
    el.dispatchEvent(new Event('input', { bubbles: true }))
    return el.value
  })()`)
}

async function readInput(cdp, placeholderPart) {
  return evalJs(cdp, `(() => {
    const inputs = [...document.querySelectorAll('input')].filter(i => i.offsetParent !== null)
    const el = inputs.find(i => (i.placeholder || '').includes(${JSON.stringify(placeholderPart)}))
    return el ? el.value : null
  })()`)
}

async function clickButton(cdp, text) {
  return evalJs(cdp, `(() => {
    const btn = [...document.querySelectorAll('button')].find(b => b.offsetParent !== null && b.innerText.includes(${JSON.stringify(text)}))
    if (!btn) return false
    btn.click()
    return true
  })()`)
}

async function waitUntil(check, message) {
  for (let i = 0; i < 60; i++) {
    if (await check()) return
    await sleep(150)
  }
  throw new Error(message)
}

async function requestMockCode(cdp) {
  if (await readInput(cdp, '邮箱') !== EMAIL) throw new Error('只能向临时测试邮箱请求验证码')
  if (!await clickButton(cdp, '获取验证码')) throw new Error('未找到获取验证码按钮')
  await waitUntil(async () => /^\d{6}$/.test(await readInput(cdp, '6 位数字')),
    '模拟验证码未自动填入，请检查本机用户服务配置')
}

async function waitForLogin(cdp) {
  await waitUntil(async () => await readInput(cdp, '请输入密码') === ''
    && await readInput(cdp, '请输入邮箱') === EMAIL, '未切回登录页或邮箱未回填')
}

async function main() {
  const env = process.env
  if (env.SPRING_PROFILES_ACTIVE !== 'local' || env.CAPTCHA_MOCK?.toLowerCase() !== 'true'
      || env.MAIL_ENABLED?.toLowerCase() !== 'false') {
    throw new Error('请在本机测试进程和用户服务设置 SPRING_PROFILES_ACTIVE=local、CAPTCHA_MOCK=true、MAIL_ENABLED=false')
  }
  fs.mkdirSync(OUT_DIR, { recursive: true })

  const edge = spawn(EDGE, [
    '--headless=new', '--disable-gpu', '--hide-scrollbars',
    `--remote-debugging-port=${DEBUG_PORT}`, `--user-data-dir=${PROFILE}`,
    '--no-first-run', '--no-default-browser-check', 'about:blank'
  ], { stdio: 'ignore' })
  let cdp
  try {
    await waitPort()
    const target = await fetchJson(`http://127.0.0.1:${DEBUG_PORT}/json/new?${encodeURIComponent('about:blank')}`, { method: 'PUT' })
    cdp = new Cdp(target.webSocketDebuggerUrl)
    await cdp.open()
    await checkPasswordReset(cdp)
  } finally {
    cdp?.ws.close()
    edge.kill()
  }
}

async function checkPasswordReset(cdp) {
  await cdp.send('Page.enable')
  await cdp.send('Runtime.enable')
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1280, height: 900, deviceScaleFactor: 1, mobile: false })

  await cdp.send('Page.navigate', { url: `${WEB}/login` })
  await sleep(2500)

  // 注册表单：两次密码不一致时应被拦截
  await evalJs(cdp, `(() => {
    const tab = [...document.querySelectorAll('.el-tabs__item')].find(e => e.innerText.includes('注册'))
    if (tab) tab.click()
    return true
  })()`)
  await sleep(600)
  await typeInto(cdp, '请输入邮箱', EMAIL)
  await typeInto(cdp, '6-32 位', OLD_PASSWORD)
  await typeInto(cdp, '请再次输入密码', 'Abc654321')
  await clickButton(cdp, '注册')
  await sleep(900)
  const registerMismatchMessage = await evalJs(cdp, 'document.querySelector(".el-message")?.innerText || ""')
  const registerMismatchBlocked = registerMismatchMessage.includes('两次输入的密码不一致')

  await typeInto(cdp, '请再次输入密码', OLD_PASSWORD)
  await requestMockCode(cdp)
  await clickButton(cdp, '注册')
  await waitForLogin(cdp)

  // 切到“找回密码”页签
  const tabClicked = await evalJs(cdp, `(() => {
    const tab = [...document.querySelectorAll('.el-tabs__item')].find(e => e.innerText.includes('找回密码'))
    if (!tab) return false
    tab.click()
    return true
  })()`)
  await sleep(800)

  await typeInto(cdp, '请输入注册邮箱', EMAIL)
  await requestMockCode(cdp)
  await typeInto(cdp, '6-32 位', NEW_PASSWORD)
  await typeInto(cdp, '请再次输入新密码', NEW_PASSWORD)
  const resetClicked = await clickButton(cdp, '重置密码')
  await waitForLogin(cdp)
  const bodyText = await evalJs(cdp, 'document.body.innerText')

  const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
  const screenshot = path.join(OUT_DIR, 'login-password-reset.png')
  fs.writeFileSync(screenshot, Buffer.from(shot.data, 'base64'))

  const oldLogin = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: EMAIL, password: OLD_PASSWORD })
  })
  const newLogin = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ email: EMAIL, password: NEW_PASSWORD })
  })

  const result = {
    email: EMAIL,
    registerMismatchBlocked,
    registerMismatchMessage,
    tabClicked,
    resetClicked,
    uiSuccessText: bodyText.includes('密码已重置'),
    oldPasswordLoginCode: oldLogin.code,
    newPasswordLoginCode: newLogin.code,
    screenshot
  }
  console.log(JSON.stringify(result, null, 2))
  if (!registerMismatchBlocked || !tabClicked
      || !resetClicked || oldLogin.code === 0 || newLogin.code !== 0 || !result.uiSuccessText) {
    process.exitCode = 1
  }
}

main().catch((e) => { console.error('UI 找回密码验证失败:', e); process.exit(1) })
