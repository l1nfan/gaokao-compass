import { defineConfig } from '@playwright/test'

const baseURL = 'http://127.0.0.1:15173'
export default defineConfig({
  testDir: './tests',
  workers: 2,
  fullyParallel: true,
  use: {
    baseURL,
    channel: process.env.PLAYWRIGHT_CHANNEL || (process.platform === 'win32' ? 'msedge' : 'chromium'),
    viewport: { width: 1440, height: 1000 },
    screenshot: 'only-on-failure'
  },
  webServer: {
    command: 'npm run dev -- --host 127.0.0.1 --port 15173 --strictPort',
    url: baseURL,
    reuseExistingServer: false
  }
})
