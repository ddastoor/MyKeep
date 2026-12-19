import { expect, test, type Page, type Route } from '@playwright/test'
import { card, fresh, newTextNote, pngBuffer } from './helpers'

/**
 * A fake Google Drive appDataFolder, so the full sync (bundle merge, media upload and download)
 * runs against the same REST calls the real one uses.
 */
class FakeDrive {
  files = new Map<string, { name: string; data: Buffer; modifiedTime: string }>()
  seq = 0
  add(name: string, data: Buffer) {
    const id = `f${++this.seq}`
    this.files.set(id, { name, data, modifiedTime: new Date().toISOString() })
    return id
  }
  byName(name: string) {
    return [...this.files.values()].find((f) => f.name === name)
  }
  async install(page: Page) {
    await page.route('https://www.googleapis.com/**', (route) => this.handle(route))
    await page.route('https://accounts.google.com/**', (r) => r.fulfill({ body: '' }))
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
      // multipart/form-data: metadata part, then the file part.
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
    if (m && req.method() === 'DELETE') { this.files.delete(m[2]); return route.fulfill({ status: 204 }) }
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

async function signedIn(page: Page) {
  await page.addInitScript(() => {
    localStorage.setItem('mykeep.clientId', 'test-client.apps.googleusercontent.com')
    sessionStorage.setItem('mykeep.token', JSON.stringify({ value: 'fake-token', expiresAt: Date.now() + 3_600_000 }))
  })
}

test('two-way sync with the Android bundle, including images', async ({ page }) => {
  const drive = new FakeDrive()
  // What the Android app (1.5.0) uploads: no attachments field, a tag with its own id.
  drive.add('mykeep_vault.json', Buffer.from(JSON.stringify({
    schemaVersion: 1, exportedAt: 1,
    tags: [{ id: 'tag-android', name: 'Travel', colorHex: 4282280796, createdAt: 1 }],
    notes: [{
      id: 'from-phone', title: 'Packing list', body: '', noteType: 'CHECKLIST', colorKey: 'ORANGE', isPinned: true, isArchived: false,
      isTrashed: false, isLocked: false, locationRadiusMeters: 150, createdAt: 1000, updatedAt: 2000, tagIds: ['tag-android'],
      checklist: [{ id: 'i1', text: 'Passport', isChecked: false, sortOrder: 0, indentLevel: 0 }],
    }],
  })))
  // A photo the updated phone app attached to another note.
  drive.add('mykeep_media_att-1', pngBuffer())
  const bundle = JSON.parse(drive.byName('mykeep_vault.json')!.data.toString())
  bundle.notes.push({
    id: 'photo-note', title: 'Receipt', body: 'scan', noteType: 'TEXT', colorKey: 'DEFAULT', isPinned: false, isArchived: false, isTrashed: false,
    isLocked: false, createdAt: 1000, updatedAt: 3000, tagIds: [], checklist: [],
    attachments: [{ id: 'att-1', type: 'IMAGE', caption: 'receipt.png', mimeType: 'image/png', durationMs: 0, createdAt: 1000, transcript: '' }],
  })
  drive.byName('mykeep_vault.json')!.data = Buffer.from(JSON.stringify(bundle))

  await drive.install(page)
  await signedIn(page)
  await fresh(page)
  await expect(card(page, 'Packing list')).toBeVisible()
  await expect(card(page, 'Packing list')).toContainText('Travel')
  await expect(card(page, 'Receipt').locator('.card-media img')).toBeVisible()

  // A new note with an image goes up to Drive: the bundle lists it and the image is its own file.
  await newTextNote(page, 'Made on the web', 'hello phone')
  await card(page, 'Made on the web').click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('file-input').setInputFiles({ name: 'pic.png', mimeType: 'image/png', buffer: pngBuffer() })
  await page.getByTestId('editor-back').click()
  await page.getByTestId('sync-button').click()
  await expect.poll(() => {
    const b = JSON.parse(drive.byName('mykeep_vault.json')!.data.toString())
    const n = b.notes.find((x: { title: string }) => x.title === 'Made on the web')
    return n ? `${n.body}|${n.attachments.length}|${drive.byName(`mykeep_media_${n.attachments[0]?.id}`) ? 'media' : 'no-media'}` : 'missing'
  }, { timeout: 15_000 }).toBe('hello phone|1|media')

  // Deleting forever on the web removes the note on the other devices too.
  await card(page, 'Packing list').click()
  await page.getByTestId('editor-more').click()
  await page.getByTestId('menu-trash').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await page.goto('./#/trash')
  await card(page, 'Packing list').getByRole('button', { name: 'Select note' }).click()
  await page.getByRole('button', { name: 'Delete forever' }).click()
  await page.getByTestId('sync-button').click()
  await expect.poll(() => {
    const b = JSON.parse(drive.byName('mykeep_vault.json')!.data.toString())
    return [b.notes.some((x: { id: string }) => x.id === 'from-phone'), b.deletedNotes.some((x: { id: string }) => x.id === 'from-phone')].join()
  }, { timeout: 15_000 }).toBe('false,true')
})
