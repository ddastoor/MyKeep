import { expect, test, type Page, type Route } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

class FakeDrive {
  files = new Map<string, { name: string; data: Buffer; modifiedTime: string }>()
  deletedIds: string[] = []
  seq = 0

  add(name: string, data: Buffer) {
    const existing = [...this.files.entries()].find(([, f]) => f.name === name)?.[0]
    const id = existing ?? `fakefile_${++this.seq}`
    this.files.set(id, { name, data, modifiedTime: new Date().toISOString() })
    return id
  }

  byName(name: string) {
    return [...this.files.values()].find((f) => f.name === name)
  }

  async install(page: Page) {
    await page.route('https://www.googleapis.com/**', (route) => this.handle(route))
    await page.route('https://accounts.google.com/**', (r) => r.fulfill({ body: '' }))
    await page.route('https://generativelanguage.googleapis.com/**', (r) =>
      r.fulfill({
        contentType: 'application/json',
        body: JSON.stringify({ models: [{ name: 'models/gemini-flash-latest' }, { name: 'models/gemini-2.5-pro' }] }),
      }),
    )
  }

  async handle(route: Route) {
    const req = route.request()
    const url = new URL(req.url())
    const json = (o: unknown) => route.fulfill({ contentType: 'application/json', body: JSON.stringify(o) })
    if (url.pathname === '/oauth2/v3/userinfo') return json({ email: 'tester@example.com' })
    if (url.pathname === '/drive/v3/files' && req.method() === 'GET') {
      const q = url.searchParams.get('q') ?? ''
      const eq = /name = '([^']+)'/.exec(q)?.[1]
      const contains = /name contains '([^']+)'/.exec(q)?.[1]
      const files = [...this.files.entries()].filter(([, f]) => (eq ? f.name === eq : contains ? f.name.includes(contains) : true))
      return json({ files: files.map(([id, f]) => ({ id, name: f.name, modifiedTime: f.modifiedTime })) })
    }
    const m = /^\/(upload\/)?drive\/v3\/files\/?([^/]*)$/.exec(url.pathname)
    if (m && req.method() === 'GET' && url.searchParams.get('alt') === 'media') {
      const f = this.files.get(m[2])
      return f ? route.fulfill({ body: f.data }) : route.fulfill({ status: 404 })
    }
    if (m && req.method() === 'POST') {
      const body = req.postDataBuffer()!
      const ct = req.headers()['content-type']
      const boundary = /boundary=(.+)$/.exec(ct)![1]
      const parts = splitMultipart(body, boundary)
      const meta = JSON.parse(parts[0].toString('utf8'))
      const id = this.add(meta.name, parts[1])
      return json({ id, name: meta.name })
    }
    if (m && req.method() === 'PATCH') {
      const f = this.files.get(m[2])!
      f.data = req.postDataBuffer()!
      return json({ id: m[2], name: f.name })
    }
    if (m && req.method() === 'DELETE') {
      this.deletedIds.push(m[2])
      this.files.delete(m[2])
      return route.fulfill({ status: 204 })
    }
    return route.fulfill({ status: 400, body: `unhandled ${req.method()} ${url}` })
  }
}

function splitMultipart(body: Buffer, boundary: string): Buffer[] {
  const out: Buffer[] = []
  const sep = Buffer.from(`--${boundary}`)
  let i = body.indexOf(sep)
  while (i >= 0) {
    const next = body.indexOf(sep, i + sep.length)
    if (next < 0) break
    const part = body.subarray(i + sep.length + 2, next - 2)
    const headerEnd = part.indexOf('\r\n\r\n')
    out.push(part.subarray(headerEnd + 4))
    i = next
  }
  return out
}

async function seedSignedIn(page: Page) {
  await page.addInitScript(() => {
    localStorage.setItem('mykeep.clientId', 'test-client.apps.googleusercontent.com')
    sessionStorage.setItem('mykeep.token', JSON.stringify({
      value: 'fake-token',
      expiresAt: Date.now() + 3_600_000,
      scopes: ['https://www.googleapis.com/auth/drive.appdata'],
    }))
  })
}

test('v1.73.0: Opt-in encrypted AI key sync uploads to Drive and unlocks inline inside note Insights on a new browser @visual', async ({ page }, info) => {
  const drive = new FakeDrive()
  await drive.install(page)
  await seedSignedIn(page)
  await fresh(page)

  // Seed a note so the fresh second browser pulls it too
  await newTextNote(page, 'Asian Store', 'Check weekend hours')

  // 1. Setup AI key on Browser 1 with opt-in encrypted sync checked
  await page.goto('./#/ai')
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await page.getByTestId('ai-key').fill('AIzaSyBrowserOneSecretKey12345')
  // 6-char password works when sync is OFF, but checking opt-in sync enforces >= 8 chars
  await page.getByTestId('ai-new-password').fill('123456')
  await page.getByTestId('ai-new-password2').fill('123456')
  await expect(page.getByTestId('ai-save')).toBeEnabled()
  await page.getByTestId('ai-sync-optin').check()
  await expect(page.getByTestId('ai-save')).toBeDisabled()
  await page.getByTestId('ai-new-password').fill('my-sync-pass-2026')
  await page.getByTestId('ai-new-password2').fill('my-sync-pass-2026')
  await expect(page.getByTestId('ai-save')).toBeEnabled()
  await page.getByTestId('ai-save').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()

  // Verify Drive received encrypted mykeep_ai_key.enc.json with ZERO plaintext key leakage
  await expect.poll(() => drive.byName('mykeep_ai_key.enc.json')?.data.toString('utf8') ?? '').toContain('"schemaVersion":1')
  const uploadedEnvRaw = drive.byName('mykeep_ai_key.enc.json')!.data.toString('utf8')
  const uploadedEnv = JSON.parse(uploadedEnvRaw)
  expect(uploadedEnv.provider).toBe('gemini')
  expect(uploadedEnv.kdf).toMatch(/^argon2id\$/)
  expect(uploadedEnv.ciphertext).toMatch(/^mkv1:/)
  expect(uploadedEnvRaw).not.toContain('AIzaSyBrowserOneSecretKey12345')
  expect(uploadedEnvRaw).not.toContain('my-sync-pass-2026')

  // Sync notes to Drive too, and verify mykeep_vault.json has the note with ZERO AI key material
  await page.goto('./#/sync')
  await page.getByRole('button', { name: 'Sync now' }).click()
  await expect(page.getByTestId('sync-overview')).toHaveAttribute('data-state', 'synced')
  const vaultRaw = drive.byName('mykeep_vault.json')?.data.toString('utf8') ?? ''
  expect(vaultRaw).toContain('Asian Store')
  expect(vaultRaw).not.toContain('AIzaSyBrowserOneSecretKey12345')
  expect(vaultRaw).not.toContain('mykeep_ai_key')

  // 2. Simulate opening MyKeep on a brand-new Windows browser (wipe localStorage + IndexedDB, then full reload!)
  await page.evaluate(async () => {
    localStorage.clear()
    localStorage.setItem('mykeep.clientId', 'test-client.apps.googleusercontent.com')
    const dbs = await indexedDB.databases()
    for (const d of dbs) if (d.name) indexedDB.deleteDatabase(d.name)
  })
  await page.goto('./#/notes')
  await page.reload()
  await expect(card(page, 'Asian Store')).toBeVisible()

  // Open note -> expand Insights -> inline "Unlock your synced AI key" card appears!
  await card(page, 'Asian Store').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-ai')).toHaveCount(0)
  await page.locator('[data-testid="note-insights"] > summary').click()
  await expect(page.getByTestId('deep-insights-sync-unlock')).toBeVisible()
  await expect(page.getByTestId('deep-insights-setup')).toHaveCount(0)

  await settle(page)
  await checkLayout(page, 'v173-insights-sync-unlock')
  await shot(page, info, 'v173-insights-sync-unlock')

  // Wrong passphrase shows error and stays locked
  await page.getByTestId('deep-insights-sync-password').fill('wrong-passphrase')
  await page.getByTestId('deep-insights-sync-submit').click()
  await expect(page.getByTestId('deep-insights-sync-unlock')).toContainText('Wrong AI sync passphrase')

  // Correct passphrase unlocks & imports key immediately -> editor AI and Deeper insights light up!
  await page.getByTestId('deep-insights-sync-password').fill('my-sync-pass-2026')
  await page.getByTestId('deep-insights-sync-submit').click()
  await expect(page.getByTestId('editor-ai')).toBeVisible()
  await expect(page.getByTestId('deep-insights-run')).toBeVisible()
  await expect(page.getByTestId('deep-insights-sync-unlock')).toHaveCount(0)
})

test('v1.73.0: Newer remote update banner, AI Settings sync controls, and local-only vs Drive delete scope @visual', async ({ page }, info) => {
  const drive = new FakeDrive()
  await drive.install(page)
  await seedSignedIn(page)
  await fresh(page)

  // Save a synced key first
  await page.goto('./#/ai')
  await page.getByTestId('ai-key').fill('AIzaSyOriginalKey1111111111')
  await page.getByTestId('ai-new-password').fill('rotate-pass-2026')
  await page.getByTestId('ai-new-password2').fill('rotate-pass-2026')
  await page.getByTestId('ai-sync-optin').check()
  await page.getByTestId('ai-save').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()
  await expect.poll(() => drive.byName('mykeep_ai_key.enc.json')).toBeTruthy()

  // Simulate another device ("Pixel 9 Pro") uploading a newer synced envelope to Drive
  const firstEnv = JSON.parse(drive.byName('mykeep_ai_key.enc.json')!.data.toString('utf8'))
  const newerEnv = {
    ...firstEnv,
    updatedAt: firstEnv.updatedAt + 60_000,
    updatedBy: 'Pixel 9 Pro',
  }
  drive.add('mykeep_ai_key.enc.json', Buffer.from(JSON.stringify(newerEnv)))

  // Trigger a Drive sync via Sync screen
  await page.goto('./#/sync')
  await page.getByRole('button', { name: 'Sync now' }).click()
  await expect(page.getByTestId('sync-overview')).toHaveAttribute('data-state', 'synced')
  await page.goto('./#/ai')
  await expect(page.getByTestId('ai-sync-update-banner')).toBeVisible()
  await expect(page.getByTestId('ai-sync-update-banner')).toContainText('Pixel 9 Pro')

  await settle(page)
  await checkLayout(page, 'v173-ai-sync-update-banner')
  await shot(page, info, 'v173-ai-sync-update-banner')

  // Wrong passphrase shows alert and keeps banner; correct passphrase applies update & dismisses banner
  await page.getByTestId('ai-sync-update-password').fill('wrong-pass')
  await page.getByTestId('ai-sync-update-submit').click()
  await expect(page.getByTestId('ai-sync-update-banner')).toContainText('Wrong AI sync passphrase')

  await page.getByTestId('ai-sync-update-password').fill('rotate-pass-2026')
  await page.getByTestId('ai-sync-update-submit').click()
  await expect(page.getByTestId('ai-sync-update-banner')).toHaveCount(0)

  // Open AI Settings -> Encrypted AI key sync section visible
  await page.getByTestId('ai-settings').click()
  await page.getByTestId('ai-sync-settings').scrollIntoViewIfNeeded()
  await expect(page.getByTestId('ai-sync-settings')).toBeVisible()
  await expect(page.getByTestId('ai-sync-push')).toBeVisible()
  await expect(page.getByTestId('ai-sync-remove-drive')).toBeVisible()

  await settle(page)
  await checkLayout(page, 'v173-ai-sync-settings')
  await shot(page, info, 'v173-ai-sync-settings')

  // Delete key -> defaults to "This device only", keeping Drive copy intact!
  await page.getByTestId('ai-delete-key').click()
  await expect(page.getByTestId('ai-delete-local-only')).toHaveAttribute('aria-pressed', 'true')
  await page.getByTestId('ai-delete-confirm').click()
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await expect(page.getByTestId('ai-sync-import')).toBeVisible()
  expect(drive.byName('mykeep_ai_key.enc.json')).toBeTruthy()
  expect(drive.deletedIds.length).toBe(0)

  // Re-import from Drive on #/ai, then delete from "This device & Google Drive" -> Drive file deleted!
  await page.getByTestId('ai-sync-import-password').fill('rotate-pass-2026')
  await page.getByTestId('ai-sync-import-submit').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()

  await page.getByTestId('ai-settings').click()
  await page.getByTestId('ai-delete-key').click()
  await page.getByTestId('ai-delete-include-drive').click()
  await expect(page.getByTestId('ai-delete-include-drive')).toHaveAttribute('aria-pressed', 'true')
  await page.getByTestId('ai-delete-confirm').click()
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await expect.poll(() => drive.byName('mykeep_ai_key.enc.json')).toBeUndefined()
  expect(drive.deletedIds.length).toBe(1)
  await expect(page.getByTestId('ai-sync-import')).toHaveCount(0)
})
