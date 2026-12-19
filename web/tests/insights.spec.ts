import { expect, test, type Page } from '@playwright/test'
import { card, fresh, shot } from './helpers'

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
  await page.getByRole('button', { name: 'Home wifi', exact: true }).click()
  await page.getByTestId('mode-edit').click()
  await page.getByRole('button', { name: 'Time reminder' }).click()
  await page.getByTestId('follow-up-chips').getByRole('button', { name: 'In 1 week' }).click()
  await expect(page.getByTestId('reminder-dialog')).toHaveCount(0)
})
