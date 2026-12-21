import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, shot } from './helpers'

// Knowledge and insight features: Ask MyKeep, related notes, graph, dashboard, habits, stats, map, search.

async function seed(page: Page) {
  await page.evaluate(async () => {
    const now = Date.now()
    const day = 86_400_000
    const base = { title: '', body: '', noteType: 'TEXT', colorKey: 'DEFAULT', isPinned: false, isArchived: false, isTrashed: false, isLocked: false, reminderTimeMillis: null, locationName: null, locationAddress: null, locationLat: null, locationLng: null, locationRadiusMeters: 150, isGeofenceActive: false, sourceFingerprint: null, recurrenceRule: null, nextResetAt: null, lastResetAt: null, lastOpenedAt: 0, sensitiveKey: null, sourceUrl: null, sourceLabel: null, checklist: [], tagIds: [], attachments: [] }
    const notes = [
      { ...base, id: 'wifi', title: 'Home wifi', body: 'The router password is blue-falcon-42. Router is in the hall cupboard.', createdAt: now - 90 * day, updatedAt: now - 90 * day, tagIds: ['home'] },
      { ...base, id: 'router', title: 'Router setup', body: 'Router admin page at 192.168.1.1, router firmware updated. See [[Home wifi]].', createdAt: now - 3 * day, updatedAt: now - 3 * day, tagIds: ['home'] },
      { ...base, id: 'goa', title: 'Goa trip', body: 'Flights to Goa on 12 Dec 2026 with Dr. Sharma. Beach hotel booking ₹25,000.', colorKey: 'TEAL', createdAt: now - 2 * day, updatedAt: now - 2 * day, locationName: 'Goa', locationLat: 15.49, locationLng: 73.82 },
      { ...base, id: 'hotel', title: 'Goa hotel', body: 'Beach hotel booking confirmation for Goa flights', createdAt: now - day, updatedAt: now - day, isArchived: true, locationName: 'Panaji', locationLat: 15.5, locationLng: 73.83 },
      { ...base, id: 'due', title: 'Call the bank', body: 'about the card', reminderTimeMillis: now + 60_000, createdAt: now, updatedAt: now },
      { ...base, id: 'old', title: 'Old trashed wifi', body: 'router password hunter2', isTrashed: true, createdAt: now - 5 * day, updatedAt: now - 5 * day },
    ]
    const tags = [{ id: 'home', name: 'Home', parentId: null, colorHex: 0xff3e6b5c, createdAt: now }]
    const req = indexedDB.open('mykeep')
    const db: IDBDatabase = await new Promise((r) => { req.onsuccess = () => r(req.result) })
    const tx = db.transaction(['notes', 'tags'], 'readwrite')
    notes.forEach((n) => tx.objectStore('notes').put(n))
    tags.forEach((t) => tx.objectStore('tags').put(t))
    await new Promise((r) => { tx.oncomplete = r })
  })
  await page.route('https://tile.openstreetmap.org/**', (r) => r.fulfill({ status: 200, contentType: 'image/png', body: Buffer.alloc(0) }))
  await page.reload()
  await expect(page.getByTestId('note-card').first()).toBeVisible()
}

test('Ask MyKeep answers with cited sources', async ({ page }, info) => {
  await fresh(page)
  await seed(page)
  await page.goto('./#/ask')
  await page.getByTestId('ask-input').fill('What is the wifi router password?')
  await page.getByTestId('ask-submit').click()
  await expect(page.getByTestId('ask-result')).toContainText('The router password is blue-falcon-42.')
  await expect(page.getByTestId('ask-source').first()).toContainText('[1] Home wifi')
  await expect(page.getByTestId('ask-result')).not.toContainText('hunter2')
  await shot(page, info, 'insights_ask')
  await page.getByTestId('ask-source').first().click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
})

test('a note shows related notes, tag suggestions and mentions', async ({ page }, info) => {
  await fresh(page)
  await seed(page)
  await card(page, 'Goa trip').click()
  await page.getByTestId('note-insights').locator('summary').click()
  await expect(page.getByTestId('related-notes')).toContainText('Goa hotel')
  await expect(page.getByTestId('entities')).toContainText('Sharma')
  await expect(page.getByTestId('entities')).toContainText('12 Dec 2026')
  await expect(page.getByTestId('entities')).toContainText('₹25,000')
  await page.locator('.editor-scroll').evaluate((el) => el.scrollTo({ top: el.scrollHeight }))
  await shot(page, info, 'insights_note_panel')
})

test('prevents duplicate and self note links from Insights and autocomplete', async ({ page }) => {
  await fresh(page)
  await seed(page)

  // Router setup already links [[Home wifi]]: Home wifi appears in Links, not as a linkable suggestion.
  await card(page, 'Router setup').click()
  await expect(page.locator('.links-box')).toContainText('Home wifi')
  await page.locator('[data-testid="note-insights"] > summary').click()
  await expect(page.getByTestId('related-notes').getByRole('button', { name: 'Link it' })).toHaveCount(0)
  await page.getByTestId('editor-back').click()

  // Goa trip is not yet linked to Goa hotel: clicking "Link it" adds [[Goa hotel]] once, removes it from Related notes, and shows it in Links.
  await card(page, 'Goa trip').click()
  await page.locator('[data-testid="note-insights"] > summary').click()
  await expect(page.getByTestId('related-notes')).toContainText('Goa hotel')
  await page.getByTestId('related-notes').getByRole('button', { name: 'Link it' }).click()
  await expect(page.locator('.links-box')).toContainText('Goa hotel')
  await expect(page.getByTestId('related-notes').getByRole('button', { name: 'Link it' })).toHaveCount(0)
  await checkLayout(page, 'insights after linking related note')

  // Switch to EDIT mode and confirm [[Goa hotel]] was inserted once and cannot be duplicated via [[ autocomplete or formatting bar.
  await page.getByTestId('mode-edit').click()
  await expect(page.getByTestId('rich-editor').locator('.rich-note-link')).toContainText('Goa hotel')
  await page.getByTestId('toggle-raw-markdown').click()
  const body = page.getByTestId('editor-body')
  const val = await body.inputValue()
  expect(val.match(/\[\[Goa hotel]]/g)).toHaveLength(1)

  await body.fill(`${val}\n[[Goa hotel`)
  await expect(page.getByTestId('link-already-linked')).toContainText('Already linked')
  await expect(page.locator('.suggest button', { hasText: 'Goa hotel' })).toHaveCount(0)

  // Typing the current note's own title prevents self-linking.
  await body.fill(`${val}\n[[Goa trip`)
  await expect(page.getByTestId('link-already-linked')).toContainText('This is the current note')

  // Unlinked notes are still offered in autocomplete.
  await body.fill(`${val}\n[[Home`)
  await expect(page.locator('.suggest button', { hasText: 'Home wifi' })).toBeVisible()

  // Formatting bar "Note link" chip refuses to wrap an already-linked title.
  const withPlain = `${val}\nGoa hotel`
  await body.fill(withPlain)
  await body.evaluate((el: HTMLTextAreaElement) => {
    const start = el.value.lastIndexOf('Goa hotel')
    el.focus()
    el.setSelectionRange(start, start + 'Goa hotel'.length)
  })
  await page.locator('.format-bar').getByRole('button', { name: 'Note link' }).click()
  await expect(page.getByText('Already linked')).toBeVisible()
  expect((await body.inputValue()).match(/\[\[Goa hotel]]/g)).toHaveLength(1)
  await checkLayout(page, 'editor duplicate link autocomplete')
})

test('search: exact phrase, in:all and suggestions', async ({ page }) => {
  await fresh(page)
  await seed(page)
  const search = page.locator('#search')
  await search.fill('"hall cupboard"')
  await expect(page.getByTestId('note-card')).toHaveCount(1)
  await search.fill('"cupboard hall"')
  await expect(page.getByTestId('note-card')).toHaveCount(0)
  await search.fill('router password')
  await expect(page.getByTestId('note-card')).toHaveCount(1)
  await search.fill('router password in:all')
  await expect(page.getByTestId('note-card')).toHaveCount(2)
  await search.press('Enter')
  await search.fill('')
  await search.click()
  await expect(page.getByTestId('search-suggestions')).toContainText('router password in:all')
  await search.fill('go')
  await expect(page.getByTestId('search-suggestions')).toContainText('Goa trip')
})

test('dashboard, habits, journal, stats, graph and map', async ({ page }, info) => {
  await fresh(page)
  await seed(page)
  await page.goto('./#/habits')
  await page.getByTestId('habit-name').fill('Walk 30 minutes')
  await page.getByTestId('habit-add').click()
  await page.getByTestId('habit-today').click()
  await expect(page.getByTestId('habit')).toContainText('1 day streak')
  await shot(page, info, 'insights_habits')

  await page.goto('./#/dashboard')
  await expect(page.getByTestId('dash-today')).toContainText('Call the bank')
  await expect(page.getByTestId('dash-resurfaced')).toContainText('Home wifi')
  await shot(page, info, 'insights_dashboard')
  await page.getByTestId('customize-dashboard').click()
  await page.getByTestId('dashboard-editor').getByLabel('Pinned', { exact: true }).uncheck()
  await expect(page.getByTestId('dash-pinned')).toHaveCount(0)
  await page.getByTestId('dash-journal-open').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-title')).toHaveValue(/^Journal · /)
  await page.getByTestId('editor-back').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await page.waitForTimeout(300)

  await page.goto('./#/stats')
  await expect(page.getByTestId('stats-screen')).toContainText('notes')
  await shot(page, info, 'insights_stats')

  await page.goto('./#/graph')
  await expect(page.getByTestId('graph-svg').locator('line').first()).toBeAttached()
  await shot(page, info, 'insights_graph')

  await page.goto('./#/map')
  await expect(page.getByTestId('map-pin')).toHaveCount(2)
  await shot(page, info, 'insights_map')

  await page.goto('./#/dashboard')
  await page.getByTestId('random-note').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
})

test('reminder dialog offers follow-ups', async ({ page }) => {
  await fresh(page)
  await seed(page)
  await page.getByRole('article', { name: 'Home wifi', exact: true }).click()
  await page.getByTestId('mode-edit').click()
  await page.getByRole('button', { name: 'Time reminder' }).click()
  await page.getByTestId('follow-up-chips').getByRole('button', { name: 'In 1 week' }).click()
  await expect(page.getByTestId('reminder-dialog')).toHaveCount(0)
})

function tinyPdf(text: string): Buffer {
  const stream = `BT /F1 18 Tf 20 100 Td (${text}) Tj ET`
  const objs = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>',
    `<< /Length ${stream.length} >>\nstream\n${stream}\nendstream`,
    '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
  ]
  let out = '%PDF-1.4\n'
  const offsets: number[] = []
  objs.forEach((o, i) => { offsets.push(out.length); out += `${i + 1} 0 obj\n${o}\nendobj\n` })
  const xref = out.length
  out += `xref\n0 ${objs.length + 1}\n0000000000 65535 f \n` + offsets.map((o) => `${String(o).padStart(10, '0')} 00000 n \n`).join('')
  out += `trailer\n<< /Size ${objs.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`
  return Buffer.from(out, 'latin1')
}

test('PDF and document attachments are searchable', async ({ page }, info) => {
  await fresh(page)
  await seed(page)
  await page.getByRole('article', { name: 'Home wifi', exact: true }).click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('file-input').setInputFiles([
    { name: 'manual.pdf', mimeType: 'application/pdf', buffer: tinyPdf('Zebra router manual') },
    { name: 'notes.txt', mimeType: 'text/plain', buffer: Buffer.from('Quokka serial number 12345') },
  ])
  await expect(page.getByTestId('document-attachment')).toHaveCount(2)
  await shot(page, info, 'insights_documents')
  await page.getByTestId('editor-back').click()
  await page.locator('#search').fill('quokka')
  await expect(page.getByTestId('note-card')).toHaveCount(1)
  await page.locator('#search').fill('zebra router')
  await expect(page.getByTestId('note-card')).toHaveCount(1)
  await page.locator('#search').fill('')
  await page.getByTestId('note-grid').getByText('Files').first().isVisible().catch(() => undefined)
})

test('encrypted backup round trip', async ({ page }) => {
  await fresh(page)
  await seed(page)
  await page.goto('./#/import')
  await page.getByTestId('secure-export-open').click()
  await page.getByTestId('secure-export-pw').fill('hunter22')
  await page.getByTestId('secure-export-pw2').fill('hunter22')
  const dl = page.waitForEvent('download')
  await page.getByTestId('secure-export-go').click()
  const file = await (await dl).path()
  const text = (await import('node:fs')).readFileSync(file, 'utf8')
  expect(text).toContain('mykeepEncrypted')
  expect(text).not.toContain('blue-falcon')
  await page.getByTestId('secure-import-file').setInputFiles(file)
  await page.getByTestId('secure-import-pw').fill('wrong-one')
  await page.getByTestId('secure-import-go').click()
  await expect(page.getByTestId('secure-import-dialog')).toContainText('Wrong password')
  await page.getByTestId('secure-import-pw').fill('hunter22')
  await page.getByTestId('secure-import-go').click()
  await expect(page.getByTestId('secure-import-dialog')).toHaveCount(0)
})

test('covers and custom order', async ({ page }, info) => {
  await fresh(page)
  await seed(page)
  await page.getByRole('article', { name: 'Goa trip', exact: true }).click()
  await page.getByTestId('editor-more').click()
  await page.getByTestId('menu-cover').click()
  await page.getByTestId('cover-ocean').click()
  await page.getByTestId('editor-back').click()
  await expect(page.getByRole('article', { name: 'Goa trip', exact: true }).getByTestId('card-cover')).toBeVisible()
  await page.getByTestId('sort-chip').click()
  await page.getByTestId('sort-custom').click()
  const titles = () => page.getByTestId('note-grid').getByTestId('note-card').evaluateAll((els) => els.map((e) => e.getAttribute('aria-label')))
  const before = await titles()
  const last = before[before.length - 1]!
  await page.getByRole('article', { name: last, exact: true }).getByRole('button', { name: 'Select note' }).click()
  await page.getByTestId('move-earlier').click()
  await expect.poll(async () => (await titles()).indexOf(last)).toBe(before.length - 2)
  await page.getByRole('button', { name: 'Cancel selection' }).click()
  await shot(page, info, 'insights_cover_custom_order')
})

test('clipboard goes to a synced note', async ({ page }) => {
  await fresh(page)
  await page.goto('./#/settings')
  await page.getByTestId('clip-text').fill('OTP 4421')
  await page.getByTestId('clip-send').click()
  await expect(page.getByTestId('clipboard-panel')).toContainText('Latest: From Web')
})

test('app lock with a passkey', async ({ page, browserName }, info) => {
  test.skip(browserName !== 'chromium' || info.project.name !== 'desktop')
  const cdp = await page.context().newCDPSession(page)
  await cdp.send('WebAuthn.enable')
  await cdp.send('WebAuthn.addVirtualAuthenticator', { options: { protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true } })
  await fresh(page)
  await page.goto('./#/settings')
  await page.getByTestId('app-lock-on').click()
  await expect(page.getByTestId('app-lock-settings')).toContainText('Turn off app lock')
  await page.reload()
  await expect(page.getByTestId('app-lock')).toBeVisible()
  await shot(page, info, 'insights_app_lock')
  await page.getByTestId('app-lock').getByRole('button', { name: 'Unlock' }).click()
  await expect(page.getByTestId('app-lock')).toHaveCount(0)
})
