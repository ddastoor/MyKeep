// The browser extension (../extension) is plain files; check its manifest points at files that exist
// and that it hands clips to this app the way App.tsx and ui/capture.tsx expect.
import { describe, expect, it } from 'vitest'
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const dir = resolve(__dirname, '../../extension')
const manifest = JSON.parse(readFileSync(resolve(dir, 'manifest.json'), 'utf8'))

describe('MyKeep browser extension', () => {
  it('is a valid Manifest V3 extension whose files exist', () => {
    expect(manifest.manifest_version).toBe(3)
    const files = [manifest.background.service_worker, manifest.action.default_popup, manifest.side_panel.default_path, ...Object.values(manifest.icons)] as string[]
    for (const f of files) expect(existsSync(resolve(dir, f)), f).toBe(true)
    expect(manifest.version).toMatch(/^\d+\.\d+\.\d+$/)
  })

  it('clips through ?clip=1 and posts screenshots as mykeep-clip-image', () => {
    const bg = readFileSync(resolve(dir, 'background.js'), 'utf8')
    expect(bg).toContain("const APP = 'https://ddastoor.github.io/MyKeep/'")
    expect(bg).toContain("clip: '1'")
    expect(bg).toContain("type: 'mykeep-clip-image'")
  })
})
