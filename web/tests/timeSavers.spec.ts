import { expect, test, type Page } from '@playwright/test'
import { card, fresh, shot } from './helpers'

// The time savers: saved searches, quick switcher, keyboard shortcuts, paste to checklist, web
// clipper, install, share as image/PDF, read aloud, daily note, snooze and bulk edit.

const DAY = 86_400_000

function dayKey(ms: number) {
  const d = new Date(ms)
  const p = (n: number) => String(n).padStart(2, '0')
  return `daily:${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

async function seed(page: Page, notes: Record<string, unknown>[]) {
  await page.evaluate(async (notes) => {
    const now = Date.now()
    const base = { title: '', body: '', noteType: 'TEXT', colorKey: 'DEFAULT', isPinned: false, isArchived: false, isTrashed: false, isLocked: false, reminderTimeMillis: null, locationName: null, locationAddress: null, locationLat: null, locationLng: null, locationRadiusMeters: 150, isGeofenceActive: false, sourceFingerprint: null, recurrenceRule: null, nextResetAt: null, lastResetAt: null, lastOpenedAt: 0, sensitiveKey: null, sourceUrl: null, sourceLabel: null, whenDone: null, expiresAt: null, doneAt: null, destructAt: null, checklist: [], tagIds: [], attachments: [], createdAt: now, updatedAt: now }
    const req = indexedDB.open('mykeep')
    const db: IDBDatabase = await new Promise((r) => { req.onsuccess = () => r(req.result) })
    const tx = db.transaction(['notes'], 'readwrite')
    notes.forEach((n) => tx.objectStore('notes').put({ ...base, ...n }))
    await new Promise((r) => { tx.oncomplete = r })
  }, notes)
  await page.reload()
  await expect(page.getByTestId('take-note')).toBeVisible()
}

const item = (id: string, text: string, isChecked = false, sortOrder = 0) => ({ id, text, isChecked, sortOrder, indentLevel: 0 })

test('saved searches: filter by words and date, save, clear and reapply', async ({ page }) => {
  await fresh(page)
  const now = Date.now()
  await seed(page, [
    { id: 'r1', title: 'Receipt: groceries', createdAt: now - 1000 },
    { id: 'r2', title: 'Receipt: old laptop', createdAt: now - 400 * DAY, updatedAt: now - 400 * DAY },
    { id: 'o1', title: 'Packing list', createdAt: now - 2000 },
  ])
  await page.locator('#search').fill('receipt')
  await page.getByTestId('date-filter').click()
  await page.getByRole('menuitem', { name: 'Created last 30 days' }).click()
  await expect(page.getByTestId('note-card')).toHaveCount(1)
  await expect(card(page, 'groceries')).toBeVisible()
  await page.getByTestId('save-search').click()
  await expect(page.getByTestId('save-search-dialog').locator('input')).toHaveValue('“receipt” · Last 30 days')
  await page.getByTestId('save-search-dialog').locator('input').fill('Receipts this month')
  await page.getByTestId('save-search-ok').click()
  const saved = page.getByTestId('saved-search').filter({ hasText: 'Receipts this month' })
  await expect(saved).toHaveAttribute('aria-pressed', 'true')

  await saved.click()
  await page.getByRole('menuitem', { name: 'Clear filters' }).click()
  await expect(page.locator('#search')).toHaveValue('')
  await expect(page.getByTestId('note-card')).toHaveCount(3)

  await page.reload()
  await page.getByTestId('saved-search').filter({ hasText: 'Receipts this month' }).click()
  await expect(page.locator('#search')).toHaveValue('receipt')
  await expect(page.getByTestId('note-card')).toHaveCount(1)
})

test('quick switcher: Ctrl+K finds a note by a few letters, or creates one', async ({ page }) => {
  await fresh(page)
  await seed(page, [
    { id: 'a', title: 'Groceries', body: 'milk' },
    { id: 'b', title: 'Packing list', body: 'passport' },
  ])
  await page.keyboard.press('Control+k')
  await expect(page.getByTestId('quick-switcher')).toBeVisible()
  await page.getByTestId('switcher-input').fill('pkl')
  await expect(page.getByTestId('switcher-row')).toHaveCount(1)
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-title')).toHaveText('Packing list')

  // Also works from inside a note.
  await page.keyboard.press('Control+k')
  await page.getByTestId('switcher-input').fill('passport')
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('read-title')).toHaveText('Packing list')
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('note-editor')).toHaveCount(0)

  await page.keyboard.press('Control+k')
  await page.getByTestId('switcher-input').fill('Holiday plans')
  await page.keyboard.press('ArrowDown')
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('editor-title')).toHaveValue('Holiday plans')
})

test('keyboard: ? lists shortcuts; j, x and e archive from the list; p pins in a note', async ({ page }) => {
  await fresh(page)
  await seed(page, [
    { id: 'a', title: 'First note', updatedAt: Date.now() },
    { id: 'b', title: 'Second note', updatedAt: Date.now() - 1000 },
  ])
  await page.keyboard.press('Shift+?')
  await expect(page.getByTestId('shortcuts-dialog')).toContainText('Jump to a note')
  await page.keyboard.press('Escape')

  await page.keyboard.press('j')
  await expect(card(page, 'First note')).toBeFocused()
  await page.keyboard.press('j')
  await expect(card(page, 'Second note')).toBeFocused()
  await page.keyboard.press('x')
  await expect(page.getByTestId('selection-bar')).toContainText('1 selected')
  await page.keyboard.press('e')
  await expect(card(page, 'Second note')).toHaveCount(0)
  await page.goto('./#/archive')
  await expect(card(page, 'Second note')).toBeVisible()

  await page.goto('./#/notes')
  await card(page, 'First note').click()
  await page.keyboard.press('p')
  await expect(page.getByRole('button', { name: 'Unpin note' })).toBeVisible()
  await page.keyboard.press('Control+Enter')
  await expect(page.getByTestId('note-editor')).toHaveAttribute('data-mode', 'edit')
})

test('paste to checklist: several pasted lines become separate items', async ({ page }) => {
  await fresh(page)
  await page.getByTestId('new-checklist').click()
  const first = page.locator('.cl-item textarea').first()
  await first.focus()
  await first.evaluate((el) => {
    const dt = new DataTransfer()
    dt.setData('text/plain', '[19/12/2026, 10:04] Shehnaz: - milk\n[19/12/2026, 10:04] Shehnaz: - [x] eggs\n• bread\n  - brown')
    el.dispatchEvent(new ClipboardEvent('paste', { clipboardData: dt, bubbles: true, cancelable: true }))
  })
  await expect(page.getByTestId('checklist-item')).toHaveCount(4)
  const texts = await page.locator('.cl-item textarea').evaluateAll((els) => els.map((e) => (e as HTMLTextAreaElement).value))
  expect(texts).toEqual(['milk', 'bread', 'brown', 'eggs'])
  await expect(page.locator('.cl-item.done textarea')).toHaveValue('eggs')
})

test('web clipper: the bookmarklet address saves the page and the selected text', async ({ page }) => {
  await fresh(page)
  await page.goto('./#/settings')
  const href = await page.getByTestId('clipper-link').getAttribute('href')
  expect(href).toMatch(/^javascript:/)
  expect(decodeURI(href!)).toContain("?clip=1&title=")
  await expect(page.getByTestId('install-panel')).toBeVisible()

  await page.goto('./?clip=1&title=' + encodeURIComponent('Best pancakes') + '&text=' + encodeURIComponent('Whisk the eggs first.') + '&url=' + encodeURIComponent('https://www.example.com/pancakes') + '#/notes')
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-title')).toHaveValue('Best pancakes')
  await expect(page.getByTestId('rich-editor').locator('.rich-quote')).toContainText('Whisk the eggs first.')
  await expect(page.getByTestId('rich-editor')).toContainText('https://www.example.com/pancakes')
  await page.getByTestId('toggle-raw-markdown').click()
  await expect(page.getByTestId('editor-body')).toHaveValue('> Whisk the eggs first.\n\nhttps://www.example.com/pancakes')
  await expect(page.getByText('Web: example.com')).toBeVisible()
})

test('share as image and PDF download a picture and a PDF of the note', async ({ page }) => {
  await fresh(page)
  await seed(page, [{ id: 'a', title: 'Trip', noteType: 'CHECKLIST', colorKey: 'TEAL', checklist: [item('i1', 'Passport'), item('i2', 'Tickets', true, 1)] }])
  await card(page, 'Trip').click()
  // No share sheet in headless Chromium, so the file is downloaded.
  await page.evaluate(() => { (navigator as { canShare?: unknown }).canShare = () => false })
  for (const [menu, ext, magic] of [['menu-share-image', 'png', '\x89PNG'], ['menu-share-pdf', 'pdf', '%PDF-1.4']] as const) {
    await page.getByTestId('editor-more').click()
    const dl = page.waitForEvent('download')
    await page.getByTestId(menu).click()
    const file = await dl
    expect(file.suggestedFilename()).toBe(`Trip.${ext}`)
    const buf = await (await import('node:fs/promises')).readFile((await file.path())!)
    expect(buf.subarray(0, magic.length).toString('latin1')).toBe(magic)
    if (ext === 'pdf') expect(buf.toString('latin1')).toContain('/Subtype /Image')
  }
})

test('read aloud shows a player with pause and stop', async ({ page }) => {
  await fresh(page)
  await seed(page, [{ id: 'a', title: 'Recipe', body: 'Mix the flour. Add water.' }])
  await page.evaluate(() => {
    // Headless Chromium has no voices; record what would be spoken.
    const spoken: string[] = []
    ;(window as unknown as { spoken: string[] }).spoken = spoken
    Object.defineProperty(window, 'speechSynthesis', { value: { speak: (u: SpeechSynthesisUtterance) => spoken.push(u.text), cancel: () => undefined, pause: () => undefined, resume: () => undefined } })
  })
  await card(page, 'Recipe').click()
  await page.getByTestId('editor-more').click()
  await page.getByTestId('menu-read-aloud').click()
  await expect(page.getByTestId('read-aloud-bar')).toBeVisible()
  expect(await page.evaluate(() => (window as unknown as { spoken: string[] }).spoken)).toEqual(['Recipe', 'Mix the flour. Add water.'])
  await page.getByRole('button', { name: 'Pause reading' }).click()
  await expect(page.getByTestId('read-aloud-bar')).toContainText('Paused')
  await page.getByRole('button', { name: 'Stop reading' }).click()
  await expect(page.getByTestId('read-aloud-bar')).toHaveCount(0)
})

test("daily note: t opens today's list with yesterday's unticked items, and reuses it", async ({ page }) => {
  await fresh(page)
  const yesterday = Date.now() - DAY
  await seed(page, [{
    id: 'y', title: 'Daily · yesterday', noteType: 'CHECKLIST', sourceFingerprint: dayKey(yesterday), createdAt: yesterday, updatedAt: yesterday,
    checklist: [item('i1', 'Call the bank'), item('i2', 'Done already', true, 1), item('i3', 'Pay rent', false, 2)],
  }])
  await page.keyboard.press('t')
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-title')).toHaveValue(/^Daily · /)
  const texts = await page.locator('.cl-item textarea').evaluateAll((els) => els.map((e) => (e as HTMLTextAreaElement).value))
  expect(texts).toEqual(['Call the bank', 'Pay rent'])
  await page.getByTestId('editor-back').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await page.keyboard.press('t')
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.keyboard.press('Escape')
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('note-card').filter({ hasText: /^Daily · (Mon|Tue|Wed|Thu|Fri|Sat|Sun)/ })).toHaveCount(1)
})

test('snooze: a due reminder shows a card; 1 hour moves the reminder', async ({ page }) => {
  await fresh(page)
  await seed(page, [{ id: 'r', title: 'Call mum', reminderTimeMillis: Date.now() - 60_000 }])
  const alert = page.getByTestId('reminder-alert')
  await expect(alert).toContainText('Call mum')
  await alert.getByTestId('snooze-1h').click()
  await expect(alert).toHaveCount(0)
  await expect(card(page, 'Call mum')).toContainText(/\d/)
  const at = await page.evaluate(async () => {
    const req = indexedDB.open('mykeep')
    const db: IDBDatabase = await new Promise((r) => { req.onsuccess = () => r(req.result) })
    return new Promise<number>((r) => { const g = db.transaction('notes').objectStore('notes').get('r'); g.onsuccess = () => r(g.result.reminderTimeMillis) })
  })
  expect(Math.abs(at - (Date.now() + 3_600_000))).toBeLessThan(60_000)
})

test('bulk edit: set a reminder on several notes at once', async ({ page }) => {
  await fresh(page)
  await seed(page, [{ id: 'a', title: 'Alpha' }, { id: 'b', title: 'Beta' }, { id: 'c', title: 'Gamma' }])
  await card(page, 'Alpha').getByRole('button', { name: 'Select note' }).click()
  await card(page, 'Beta').getByRole('button', { name: 'Select note' }).click()
  await page.getByRole('button', { name: 'More bulk actions' }).click()
  await page.getByTestId('bulk-reminder').click()
  await page.getByTestId('reminder-dialog').getByRole('button', { name: 'Tomorrow morning' }).click()
  await page.getByTestId('reminder-dialog').getByRole('button', { name: 'Save' }).click()
  await expect(card(page, 'Alpha').locator('.badge')).toContainText('Tomorrow')
  await expect(card(page, 'Beta').locator('.badge')).toContainText('Tomorrow')
  await expect(card(page, 'Gamma').locator('.badge')).toHaveCount(0)
})

test('time savers tour @visual', async ({ page }, info) => {
  await fresh(page)
  const now = Date.now()
  await seed(page, [
    { id: 'a', title: 'Groceries for the long weekend trip to the hills', body: 'milk, eggs', colorKey: 'YELLOW' },
    { id: 'b', title: 'Packing list', noteType: 'CHECKLIST', checklist: [item('i1', 'Passport'), item('i2', 'Chargers for every device', false, 1)] },
    { id: 'c', title: 'Call the plumber about the kitchen sink', reminderTimeMillis: now - 60_000 },
  ])
  await expect(page.getByTestId('reminder-alert')).toBeVisible()
  await shot(page, info, '60_reminder_alert')
  await page.getByRole('button', { name: 'Dismiss reminder' }).click()

  await page.locator('#search').fill('groceries')
  await page.getByTestId('date-filter').click()
  await page.getByRole('menuitem', { name: 'Created this month' }).click()
  await page.getByTestId('save-search').click()
  await shot(page, info, '61_save_search')
  await page.getByTestId('save-search-ok').click()
  await shot(page, info, '62_saved_search_chip')
  await page.getByTestId('saved-search').first().click()
  await page.getByRole('menuitem', { name: 'Clear filters' }).click()

  await page.keyboard.press('Control+k')
  await page.getByTestId('switcher-input').fill('pa')
  await shot(page, info, '63_quick_switcher')
  await page.keyboard.press('Escape')
  await page.keyboard.press('Shift+?')
  await shot(page, info, '64_shortcuts')
  await page.keyboard.press('Escape')

  await page.evaluate(() => Object.defineProperty(window, 'speechSynthesis', { value: { speak: () => undefined, cancel: () => undefined, pause: () => undefined, resume: () => undefined } }))
  await card(page, 'Packing list').click()
  await page.getByTestId('editor-more').click()
  await shot(page, info, '65_note_menu_share')
  await page.getByTestId('menu-read-aloud').click()
  await shot(page, info, '66_read_aloud')
  await page.getByRole('button', { name: 'Stop reading' }).click()
  await page.getByTestId('editor-back').click()

  await card(page, 'Groceries').getByRole('button', { name: 'Select note' }).click()
  await card(page, 'Packing list').getByRole('button', { name: 'Select note' }).click()
  await page.getByRole('button', { name: 'More bulk actions' }).click()
  await shot(page, info, '67_bulk_menu')
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: 'Cancel selection' }).click()

  await page.keyboard.press('t')
  await shot(page, info, '68_daily_note')
})
