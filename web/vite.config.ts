import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { readFileSync, writeFileSync, existsSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import type { Plugin } from 'vite'
import { fileURLToPath } from 'node:url'

// The web app shows the same version as the Android APK: both come from gradle.properties.
const gradleProps = readFileSync(fileURLToPath(new URL('../gradle.properties', import.meta.url)), 'utf8')
const versionName = /^mykeep\.versionName=(.+)$/m.exec(gradleProps)?.[1]?.trim() ?? '0.0.0'

/** Writes the built file list and version into sw.js, so installing the app caches everything. */
function precacheServiceWorker(): Plugin {
  let files: string[] = []
  let outDir = 'dist'
  return {
    name: 'mykeep-precache',
    apply: 'build',
    configResolved(c) { outDir = c.build.outDir },
    generateBundle(_, bundle) {
      files = Object.keys(bundle).filter((f) => !f.endsWith('.map') && f !== 'index.html')
    },
    writeBundle() {
      const sw = join(outDir, 'sw.js')
      if (!existsSync(sw)) return
      const fonts = existsSync(join(outDir, 'fonts')) ? readdirSync(join(outDir, 'fonts')).map((f) => `fonts/${f}`) : []
      const extra = ['manifest.webmanifest', 'icon-192.png', 'icon-512.png', 'empty-notes.jpg', ...fonts]
      const src = readFileSync(sw, 'utf8')
        .replace("const CACHE = 'mykeep-v1'", `const CACHE = 'mykeep-${versionName}-${Date.now().toString(36)}'`)
        .replace('const PRECACHE = []', `const PRECACHE = ${JSON.stringify([...files, ...extra].map((f) => './' + f))}`)
      writeFileSync(sw, src)
    },
  }
}

export default defineConfig({
  // Served from https://ddastoor.github.io/MyKeep/
  base: process.env.MYKEEP_BASE ?? '/MyKeep/',
  plugins: [react(), precacheServiceWorker()],
  define: {
    __APP_VERSION__: JSON.stringify(versionName),
    __GITHUB_REPO__: JSON.stringify('ddastoor/MyKeep'),
  },
  build: {
    target: 'es2022',
    sourcemap: true,
    rolldownOptions: {
      output: {
        codeSplitting: {
          groups: [
            { name: 'vendor-react', test: /node_modules[\\/](react|react-dom|scheduler)[\\/]/ },
            { name: 'vendor-crypto', test: /node_modules[\\/]hash-wasm[\\/]/ },
          ],
        },
      },
    },
  },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.ts'],
    setupFiles: ['fake-indexeddb/auto'],
  },
} as any)
