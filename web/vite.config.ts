import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

// The web app shows the same version as the Android APK: both come from gradle.properties.
const gradleProps = readFileSync(fileURLToPath(new URL('../gradle.properties', import.meta.url)), 'utf8')
const versionName = /^mykeep\.versionName=(.+)$/m.exec(gradleProps)?.[1]?.trim() ?? '0.0.0'

export default defineConfig({
  // Served from https://ddastoor.github.io/MyKeep/
  base: process.env.MYKEEP_BASE ?? '/MyKeep/',
  plugins: [react()],
  define: {
    __APP_VERSION__: JSON.stringify(versionName),
    __GITHUB_REPO__: JSON.stringify('ddastoor/MyKeep'),
  },
  build: { target: 'es2022', sourcemap: true },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.ts'],
    setupFiles: ['fake-indexeddb/auto'],
  },
} as any)
