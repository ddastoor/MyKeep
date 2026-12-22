import { expect, test, type Page, type Route } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, pngBuffer } from './helpers'

/**
 * A fake Google Drive appDataFolder, so the full sync (bundle merge, media upload and download)
 * runs against the same REST calls the real one uses.
 */
class FakeDrive {
  files = new Map<string, { name: string; data: Buffer; modifiedTime: string }>()
  permissions: { fileId: string; email: string }[] = []
  seq = 0
  add(name: string, data: Buffer) {
    const id = `fakefile_${++this.seq}`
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
    const perm = /^\/drive\/v3\/files\/([^/]+)\/permissions$/.exec(url.pathname)
    if (perm && req.method() === 'POST') {
      this.permissions.push({ fileId: perm[1], email: JSON.parse(req.postData() ?? '{}').emailAddress })
      return json({ id: 'p1' })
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
    sessionStorage.setItem('mykeep.token', JSON.stringify({
      value: 'fake-token', expiresAt: Date.now() + 3_600_000,
      scopes: ['https://www.googleapis.com/auth/drive.appdata', 'https://www.googleapis.com/auth/drive.file', 'https://www.googleapis.com/auth/drive'],
    }))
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

test('live shared lists: share, sync both ways, join, stop, and the links travel to the phone', async ({ page }) => {
  const drive = new FakeDrive()
  // A list someone else shared, and a list the phone already shares (learned through the bundle).
  const doc = (title: string, items: { id: string; text: string; isChecked: boolean }[]) =>
    Buffer.from(JSON.stringify({ format: 'mykeep-shared-list', version: 1, title, updatedAt: 1, items: items.map((i) => ({ ...i, indentLevel: 0 })) }))
  const friendsFile = drive.add('Party (MyKeep list).json', doc('Party', [{ id: 'p1', text: 'Balloons', isChecked: false }]))
  const phoneFile = drive.add('Chores (MyKeep list).json', doc('Chores', [{ id: 'c1', text: 'Dishes', isChecked: false }]))
  drive.add('mykeep_vault.json', Buffer.from(JSON.stringify({
    schemaVersion: 2, exportedAt: 1, tags: [],
    notes: [{ id: 'chores', title: 'Chores', body: '', noteType: 'CHECKLIST', colorKey: 'DEFAULT', isPinned: false, isArchived: false,
      isTrashed: false, isLocked: false, createdAt: 1000, updatedAt: 2000, tagIds: [],
      checklist: [{ id: 'c1', text: 'Dishes', isChecked: false, sortOrder: 0, indentLevel: 0 }] }],
    deletedNotes: [],
    sharedLists: [{ noteId: 'chores', fileId: phoneFile, isOwner: true, sharedWith: 'kid@example.com' }],
  })))
  await drive.install(page)
  await signedIn(page)
  await fresh(page)
  await expect(card(page, 'Chores')).toBeVisible()
  await page.goto('./#/shared')
  await expect(page.getByTestId('shared-list')).toHaveCount(1)
  await expect(page.getByTestId('shared-list')).toContainText('kid@example.com')

  // Someone ticks Dishes in Drive: the web picks it up.
  drive.files.get(phoneFile)!.data = doc('Chores', [{ id: 'c1', text: 'Dishes', isChecked: true }, { id: 'c2', text: 'Laundry', isChecked: false }])
  await page.getByRole('button', { name: 'Sync all shared lists' }).click()
  await page.goto('./#/notes')
  await expect(card(page, 'Chores')).toContainText('Laundry')

  // Share a new checklist from the web.
  await page.getByTestId('new-checklist').click()
  await page.getByTestId('editor-title').fill('Groceries')
  await page.locator('.cl-item textarea').first().click()
  await page.keyboard.type('Milk')
  await page.getByTestId('editor-more').click()
  await page.getByTestId('menu-share-live').click()
  await page.getByTestId('share-live-emails').fill('friend@example.com')
  await page.getByTestId('share-live-confirm').click()
  await expect(page.locator('.toast', { hasText: 'Shared live with friend@example.com' })).toBeVisible()
  const groceries = [...drive.files.entries()].find(([, f]) => f.name === 'Groceries (MyKeep list).json')!
  expect(JSON.parse(groceries[1].data.toString()).items.map((i: { text: string }) => i.text)).toEqual(['Milk'])
  expect(drive.permissions).toEqual([{ fileId: groceries[0], email: 'friend@example.com' }])
  await page.keyboard.press('Escape')
  await page.getByTestId('editor-back').click()

  // The bundle tells the phone which notes are linked to which files.
  await page.getByTestId('sync-button').click()
  await expect.poll(() => {
    const b = JSON.parse(drive.byName('mykeep_vault.json')!.data.toString())
    return (b.sharedLists ?? []).map((l: { fileId: string }) => l.fileId).sort().join()
  }, { timeout: 15_000 }).toBe([phoneFile, groceries[0]].sort().join())

  // Join the friend's list.
  await page.goto('./#/shared')
  await page.getByTestId('join-shared-list-input').fill(`https://drive.google.com/file/d/${friendsFile}/view?usp=sharing`)
  await page.getByTestId('join-shared-list-button').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-title')).toHaveText('Party')
  await page.getByTestId('editor-back').click()
  await expect(page.getByTestId('shared-list')).toHaveCount(3)

  // An edit here goes to the shared file soon after the note is closed.
  await page.goto('./#/notes')
  await card(page, 'Chores').click()
  await page.getByTestId('mode-edit').click()
  await page.locator('.cl-item textarea').last().click()
  await page.keyboard.press('End')
  await page.keyboard.press('Enter')
  await page.keyboard.type('Vacuum')
  await page.getByTestId('editor-back').click()
  await page.getByTestId('unsaved-save').click()
  await expect.poll(() => JSON.parse(drive.files.get(phoneFile)!.data.toString()).items.map((i: { text: string }) => i.text).sort().join(), { timeout: 15_000 })
    .toBe('Dishes,Laundry,Vacuum')

  // Stopping on the web stops it on the phone too.
  await card(page, 'Chores').click()
  await page.getByTestId('editor-more').click()
  await page.getByTestId('menu-share-live').click()
  await page.getByTestId('share-live-stop').click()
  await page.getByTestId('editor-back').click()
  await page.getByTestId('sync-button').click()
  await expect.poll(() => {
    const b = JSON.parse(drive.byName('mykeep_vault.json')!.data.toString())
    return [(b.sharedLists ?? []).some((l: { fileId: string }) => l.fileId === phoneFile), (b.stoppedSharedLists ?? []).some((t: { id: string }) => t.id === phoneFile)].join()
  }, { timeout: 15_000 }).toBe('false,true')
})

test('automatic sync: an edit reaches Drive on its own, waits while offline, and goes up once back online', async ({ page, context }) => {
  const drive = new FakeDrive()
  await drive.install(page)
  await signedIn(page)
  await fresh(page)
  await expect(page.getByTestId('sync-button')).toHaveAttribute('data-state', 'synced', { timeout: 15_000 })

  // No tap on the sync button: the change goes up a few seconds after the edit.
  await newTextNote(page, 'Auto synced', 'no button needed')
  await expect.poll(() => drive.byName('mykeep_vault.json')?.data.toString().includes('Auto synced') ?? false, { timeout: 15_000 }).toBe(true)
  await expect(page.getByTestId('sync-button')).toHaveAttribute('data-state', 'synced', { timeout: 15_000 })

  // Offline: the edit is kept and shown as waiting.
  await context.setOffline(true)
  await newTextNote(page, 'Written offline', 'waits for the network')
  await expect(page.getByTestId('sync-button')).toHaveAttribute('data-state', 'offline', { timeout: 15_000 })
  await expect(page.getByTestId('sync-button')).toHaveAttribute('aria-label', /1 change waiting/)
  expect(drive.byName('mykeep_vault.json')!.data.toString()).not.toContain('Written offline')

  // Back online: it syncs straight away.
  await context.setOffline(false)
  await expect.poll(() => drive.byName('mykeep_vault.json')!.data.toString().includes('Written offline'), { timeout: 15_000 }).toBe(true)
  await expect(page.getByTestId('sync-button')).toHaveAttribute('data-state', 'synced', { timeout: 15_000 })
})

test('automatic sync: an expired Google sign-in says so instead of stopping quietly', async ({ page }) => {
  const drive = new FakeDrive()
  await drive.install(page)
  await page.addInitScript(() => localStorage.setItem('mykeep.clientId', 'test-client.apps.googleusercontent.com'))
  await fresh(page)
  await newTextNote(page, 'Needs sign in', 'kept here until then')
  // Signed in before (the account is remembered), but Google's sign-in has run out.
  await page.evaluate(() => new Promise<void>((resolve, reject) => {
    const open = indexedDB.open('mykeep')
    open.onerror = () => reject(open.error)
    open.onsuccess = () => {
      const tx = open.result.transaction('kv', 'readwrite')
      tx.objectStore('kv').put({ email: 'tester@example.com', lastSyncedAt: Date.now() - 60_000 }, 'account')
      tx.oncomplete = () => { open.result.close(); resolve() }
    }
  }))
  await page.reload()
  const button = page.getByTestId('sync-button')
  await expect(button).toHaveAttribute('data-state', 'signin', { timeout: 15_000 })
  await expect(button).toHaveAttribute('aria-label', /Sign in again to sync \(1 change waiting\)/)
  // The button's "signin" state class once picked up the sign-in screen's full-height style,
  // stretching the top bar over the whole page.
  expect((await page.locator('.topbar').boundingBox())!.height).toBeLessThan(90)
  await page.goto('./#/sync')
  await expect(page.getByTestId('sync-overview')).toContainText('Sign in again to sync')
})

test('Sync screen records recent sync activity and clears it cleanly', async ({ page }) => {
  const drive = new FakeDrive()
  await drive.install(page)
  await signedIn(page)
  await fresh(page)
  await expect(page.getByTestId('sync-button')).toHaveAttribute('data-state', 'synced', { timeout: 15_000 })

  await page.goto('./#/sync')
  const history = page.getByTestId('sync-history')
  await expect(history).toContainText('Recent sync activity (1)')
  await history.locator('summary').click()
  await expect(history).toContainText('Synced')
  await expect(history).toContainText('Uploaded 0 notes, pulled 0 updates')
  await checkLayout(page, 'sync screen with recent activity open')

  await page.getByTestId('sync-history-clear').click()
  await expect(history).toContainText('No sync runs recorded yet.')
})
