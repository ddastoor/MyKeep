import { defineConfig, devices } from '@playwright/test'

// UI and visual tests. Each project is a screen size the layout must hold up on.
const exe = process.env.PW_CHROMIUM_PATH
const launchOptions = {
  ...(exe ? { executablePath: exe } : {}),
  args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream'],
}

export default defineConfig({
  testDir: 'tests',
  timeout: 60_000,
  fullyParallel: true,
  workers: process.env.CI ? 2 : 3,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: 'http://localhost:4173/MyKeep/',
    launchOptions,
    permissions: ['microphone', 'camera', 'notifications', 'clipboard-read', 'clipboard-write'],
    trace: 'off',
  },
  webServer: {
    command: 'npm run preview',
    url: 'http://localhost:4173/MyKeep/',
    reuseExistingServer: !process.env.CI,
  },
  projects: [
    { name: 'desktop', use: { viewport: { width: 1440, height: 900 } } },
    { name: 'desktop-dark', use: { viewport: { width: 1280, height: 800 }, colorScheme: 'dark' }, grep: /@visual/ },
    { name: 'tablet', use: { viewport: { width: 820, height: 1180 }, hasTouch: true }, grep: /@visual/ },
    { name: 'phone', use: { ...devices['Pixel 7'], defaultBrowserType: 'chromium' } },
    { name: 'small-phone', use: { viewport: { width: 320, height: 640 }, hasTouch: true, isMobile: true, deviceScaleFactor: 2 }, grep: /@visual/ },
    { name: 'phone-landscape', use: { viewport: { width: 915, height: 412 }, hasTouch: true, isMobile: true }, grep: /@visual/ },
  ],
})
