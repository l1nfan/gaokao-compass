// 验证智能推荐页的下拉菜单（专业倾向/院校倾向/批次/选科要求）是否有选项
// 用法：node scripts/ui_recommend_dropdowns.mjs
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { STUDENT } from './demo_auth.mjs'

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const WEB = 'http://127.0.0.1:5173'
const API = 'http://127.0.0.1:8080'
const DEBUG_PORT = 9225
const OUT_DIR = path.resolve('.workbuddy/tmp/ui')
const PROFILE = (process.env.TEMP || '.') + '\\dsh-edge-recommend-options'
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

// 点击包含指定 label 的表单项中的 el-select，返回当前可见下拉选项文本
const openSelectByLabel = (label) => `(() => {
  const item = [...document.querySelectorAll('.el-form-item')]
    .find(fi => fi.offsetParent !== null && (fi.innerText || '').includes(${JSON.stringify(label)}))
  if (!item) return { found: false, reason: 'form-item not found' }
  const wrapper = item.querySelector('.el-select__wrapper') || item.querySelector('.el-select')
  if (!wrapper) return { found: false, reason: 'select not found' }
  wrapper.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }))
  wrapper.click()
  return { found: true }
})()`

const readDropdown = `(() => {
  const drops = [...document.querySelectorAll('.el-select-dropdown')].filter(d => d.offsetParent !== null)
  if (!drops.length) return []
  const drop = drops[drops.length - 1]
  return [...drop.querySelectorAll('.el-select-dropdown__item')].map(e => e.innerText.trim()).filter(Boolean)
})()`

async function main() {
  fs.mkdirSync(OUT_DIR, { recursive: true })
  const login = await fetchJson(`${API}/api/user/auth/login`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(STUDENT)
  })
  if (login.code !== 0) throw new Error('登录失败: ' + login.message)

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

  await cdp.send('Page.navigate', { url: `${WEB}/login` })
  await sleep(1500)
  await evalJs(cdp, `localStorage.setItem('token', ${JSON.stringify(login.data.token)}); localStorage.setItem('user', ${JSON.stringify(JSON.stringify(login.data.user))}); 'ok'`)
  await cdp.send('Page.navigate', { url: `${WEB}/recommend` })
  await sleep(7000)

  const result = {}
  for (const [key, label] of [
    ['专业倾向', '专业倾向'],
    ['院校倾向', '院校倾向'],
    ['批次', '批次'],
    ['选科要求', '选科要求']
  ]) {
    // 先关闭其他下拉，避免干扰
    await evalJs(cdp, `document.body.click()`)
    await sleep(300)
    const opened = await evalJs(cdp, openSelectByLabel(label))
    await sleep(800)
    const options = await evalJs(cdp, readDropdown)
    result[key] = {
      opened: !!(opened && opened.found),
      reason: opened ? opened.reason : '',
      optionCount: options.length,
      sample: options.slice(0, 6)
    }
    // 关闭当前下拉，避免多个下拉同时展开
    await cdp.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 })
    await cdp.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 })
    await sleep(500)
  }

  // 重新打开“专业倾向”下拉并截图作为证据
  await evalJs(cdp, `document.body.click()`)
  await sleep(300)
  await evalJs(cdp, openSelectByLabel('专业倾向'))
  await sleep(800)
  const shot = await cdp.send('Page.captureScreenshot', { format: 'png' })
  const screenshot = path.join(OUT_DIR, 'recommend-dropdowns.png')
  fs.writeFileSync(screenshot, Buffer.from(shot.data, 'base64'))

  try { cdp.ws.close() } catch (e) {}
  try { edge.kill() } catch (e) {}

  result.screenshot = screenshot
  console.log(JSON.stringify(result, null, 2))
  const ok = ['专业倾向', '院校倾向', '批次', '选科要求'].every((k) => result[k].opened && result[k].optionCount > 0)
  if (!ok) process.exitCode = 1
}

main().catch((e) => { console.error('下拉菜单验证失败:', e); process.exit(1) })
