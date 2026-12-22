import { expect, test, type Page } from '@playwright/test'
import { card, fresh, pngBuffer, shot } from './helpers'

// Messaging and capture: WhatsApp lists and replies, WhatsApp chat import, tap-to-act chips,
// Google Maps places, slash commands, expiry tracker, On this day, QR sharing, desktop shortcut,
// pasting images on the home screen and the browser-extension screenshot handoff.

const DAY = 86_400_000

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

/** External sites (WhatsApp, Google Maps) answer with a stub page, so tests stay offline. */
async function stubExternal(page: Page) {
  await page.context().route(/^https:\/\/(wa\.me|www\.google\.com)\//, (r) => r.fulfill({ contentType: 'text/html', body: '<p>stub</p>' }))
}

const item = (id: string, text: string, isChecked = false, sortOrder = 0) => ({ id, text, isChecked, sortOrder, indentLevel: 0 })

async function openMenuItem(page: Page, testId: string) {
  await page.getByTestId('editor-more').click()
  await page.getByTestId(testId).click()
}

test('send a list to WhatsApp and tick items off from the reply', async ({ page, context }, info) => {
  await stubExternal(page)
  await fresh(page)
  await seed(page, [{ id: 'g', title: 'Groceries', noteType: 'CHECKLIST', checklist: [item('a', 'Milk', false, 0), item('b', 'Eggs', false, 1), item('c', 'Brown bread', false, 2)] }])
  await card(page, 'Groceries').click()
  const popup = context.waitForEvent('page')
  await openMenuItem(page, 'menu-whatsapp')
  const wa = await popup
  expect(decodeURIComponent(wa.url())).toContain('*Groceries*\n☐ Milk\n☐ Eggs\n☐ Brown bread')
  await wa.close()

  await openMenuItem(page, 'menu-tick-reply')
  await page.getByTestId('tick-reply-text').fill('☑ Milk\ngot brown bread')
  await expect(page.getByTestId('tick-reply-matches').locator('li')).toHaveText(['Milk', 'Brown bread'])
  await shot(page, info, 'capture_tick_reply')
  await page.getByTestId('tick-reply-apply').click()
  await expect(page.getByText('Ticked 2 items')).toBeVisible()
  await expect(page.getByText('2 checked items')).toBeVisible()
})

test('import a WhatsApp chat export as a checklist', async ({ page }) => {
  await fresh(page)
  await page.getByTestId('fab').click()
  await page.getByTestId('fab-whatsapp').click()
  const chat = '19/12/2026, 10:15 - Mum: Milk\nEggs\n19/12/2026, 10:16 - Dad: <Media omitted>\n20/12/2026, 08:01 - Dad: Rice\n'
  await page.getByTestId('whatsapp-file').setInputFiles({ name: 'WhatsApp Chat with Family.txt', mimeType: 'text/plain', buffer: Buffer.from(chat) })
  await expect(page.getByTestId('whatsapp-preview')).toContainText('3 items: Milk, Eggs, Rice')
  await page.getByTestId('whatsapp-import-save').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-title')).toHaveText('Family (WhatsApp)')
  await expect(page.getByTestId('checklist')).toContainText('Rice')
})

test('tap-to-act chips for numbers, addresses and UPI IDs', async ({ page }, info) => {
  await fresh(page)
  await seed(page, [{ id: 't', title: 'Plumber', body: 'Raju +91 98765 43210\nAddress: 12, 5th Cross Road, Indiranagar, Bengaluru 560038\nUPI raju@okicici' }])
  await card(page, 'Plumber').click()
  const row = page.getByTestId('tap-to-act')
  await expect(row).toBeVisible()
  await expect(row.getByRole('button', { name: /WhatsApp/ })).toBeVisible()
  await expect(row.getByRole('button', { name: /Cross Road/ })).toBeVisible()
  await expect(row.getByRole('button', { name: /raju@okicici/ })).toBeVisible()
  await shot(page, info, 'capture_tap_to_act')
})

test('save a place from a Google Maps link, with directions', async ({ page, context }) => {
  await stubExternal(page)
  await fresh(page)
  await page.getByTestId('fab').click()
  await page.getByTestId('fab-place').click()
  await page.getByTestId('place-text').fill('Toit\n298, 100 Feet Rd, Indiranagar, Bengaluru 560038\nhttps://maps.app.goo.gl/AbC123')
  await page.getByTestId('place-save').click()
  await expect(page.getByTestId('read-title')).toHaveText('Toit')
  const popup = context.waitForEvent('page')
  await page.getByTestId('tap-to-act').getByRole('button', { name: 'Directions' }).click()
  const maps = await popup
  expect(maps.url()).toContain('google.com/maps/dir/?api=1&destination=Toit')
  await maps.close()
})

test('a shared Google Maps link becomes a place note', async ({ page }) => {
  await fresh(page)
  await page.goto('./?title=Lalbagh&text=' + encodeURIComponent('https://www.google.com/maps/place/Lalbagh+Botanical+Garden/@12.9507,77.5848,17z'))
  await expect(page.getByTestId('read-title')).toHaveText('Lalbagh Botanical Garden')
})

test('slash commands insert a checklist item, a date and a table', async ({ page }, info) => {
  await fresh(page)
  await page.getByTestId('take-note').click()
  const body = page.getByTestId('editor-body')
  await body.pressSequentially('Shopping /')
  await expect(page.getByTestId('slash-menu')).toBeVisible()
  await shot(page, info, 'capture_slash_menu')
  await body.pressSequentially('todo')
  await page.keyboard.press('Enter')
  await page.keyboard.type('Milk')
  await expect(page.getByTestId('rich-editor').locator('input[type="checkbox"]')).toHaveCount(1)
  await expect(page.getByTestId('rich-editor')).toContainText('Milk')
  await page.keyboard.press('Enter')
  await page.keyboard.type('/tab')
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('rich-editor').getByTestId('md-table')).toBeVisible()
  await page.keyboard.type('/xyz')
  await expect(page.getByTestId('slash-menu')).toHaveCount(0)
  await page.getByTestId('toggle-raw-markdown').click()
  const raw = await page.getByTestId('editor-body').inputValue()
  expect(raw).toContain('Shopping \n- [ ] Milk')
  expect(raw).toMatch(/\| Column 1 \| Column 2 \| Column 3 \|/)
})

test('expiry tracker: set an expiry date, reminder 30 days before, listed on the tracker', async ({ page }, info) => {
  await fresh(page)
  await seed(page, [{ id: 'p', title: 'Passport', body: 'Number Z1234567' }, { id: 'w', title: 'Laptop warranty', body: 'Valid until: 01/01/2020' }])
  await card(page, 'Passport').click()
  await openMenuItem(page, 'menu-expiry')
  const d = new Date(Date.now() + 100 * DAY)
  const iso = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  await page.getByTestId('expiry-date').fill(iso)
  await page.getByTestId('expiry-save').click()
  await expect(page.getByText(/Expiry set\. Reminder on/)).toBeVisible()
  await expect(page.getByTestId('read-body')).toContainText('Expires:')
  await page.getByTestId('editor-back').click()
  await page.goto('./#/expiry')
  await expect(page.getByTestId('expiry-row')).toHaveCount(2)
  await expect(page.getByTestId('expiry-row').first()).toContainText('Laptop warranty')
  await expect(page.getByTestId('expiry-row').nth(1)).toContainText('reminder')
  await shot(page, info, 'capture_expiry_tracker')
})

test('notes with an Expires line get a reminder automatically', async ({ page }) => {
  await fresh(page)
  const d = new Date(Date.now() + 90 * DAY)
  await seed(page, [{ id: 'i', title: 'Car insurance', body: `Expires: ${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}` }])
  await expect(page.getByText('Reminder set 30 days before an expiry date')).toBeVisible({ timeout: 10_000 })
})

test('on this day shows notes from earlier years', async ({ page }, info) => {
  await fresh(page)
  const now = new Date()
  const lastYear = new Date(now.getFullYear() - 1, now.getMonth(), now.getDate(), 10).getTime()
  await seed(page, [{ id: 'o', title: 'Trip to Goa plans', createdAt: lastYear, updatedAt: lastYear }])
  await expect(page.getByTestId('on-this-day')).toContainText('1 year ago')
  await shot(page, info, 'capture_on_this_day')
  await page.getByTestId('on-this-day').getByRole('button', { name: 'Hide for today' }).click()
  await expect(page.getByTestId('on-this-day')).toHaveCount(0)
  await page.waitForTimeout(300)
  await page.reload()
  await expect(page.getByTestId('take-note')).toBeVisible()
  await expect(page.getByTestId('on-this-day')).toHaveCount(0)
})

test('share a note by QR code and receive it from the link', async ({ page }, info) => {
  await fresh(page)
  await seed(page, [{ id: 'q', title: 'Wifi', body: 'Network: Home\nPassword: hunter2' }])
  await card(page, 'Wifi').click()
  await openMenuItem(page, 'menu-qr')
  await expect(page.getByTestId('qr-code')).toBeVisible()
  await shot(page, info, 'capture_qr')
  await page.getByRole('button', { name: 'Copy link' }).click()
  const link = await page.evaluate(() => navigator.clipboard.readText())
  expect(link).toContain('#/qr?d=')
  await page.goto('./#/qr?d=' + link.split('d=')[1])
  await expect(page.getByTestId('qr-receive')).toContainText('Password: hunter2')
  await page.getByTestId('qr-save').click()
  await expect(page.getByText('Saved to MyKeep')).toBeVisible()
})

test('desktop shortcut to a note downloads a shortcut file', async ({ page }) => {
  await fresh(page)
  await seed(page, [{ id: 's', title: 'Groceries', body: 'x' }])
  await card(page, 'Groceries').click()
  await openMenuItem(page, 'menu-shortcut')
  await expect(page.getByTestId('shortcut-link')).toHaveAttribute('href', /#\/notes\?note=s$/)
  const dl = page.waitForEvent('download')
  await page.getByTestId('shortcut-download').click()
  expect((await dl).suggestedFilename()).toMatch(/^Groceries\.(url|webloc|desktop)$/)
})

test('pasting an image on the home screen makes a new note; the extension can send a screenshot', async ({ page }) => {
  await fresh(page)
  const b64 = pngBuffer().toString('base64')
  await page.evaluate(async (b64) => {
    const bytes = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))
    const dt = new DataTransfer()
    dt.items.add(new File([bytes], 'shot.png', { type: 'image/png' }))
    window.dispatchEvent(new ClipboardEvent('paste', { clipboardData: dt, bubbles: true, cancelable: true }))
  }, b64)
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('attachment-image')).toHaveCount(1)
  await page.getByTestId('editor-back').click()

  await page.evaluate((b64) => window.postMessage({ type: 'mykeep-clip-image', dataUrl: `data:image/png;base64,${b64}`, title: 'Example page', url: 'https://example.com/a' }, location.origin), b64)
  await expect(page.getByTestId('read-title')).toHaveText('Example page')
  await expect(page.getByTestId('attachment-image')).toHaveCount(1)
})

test('a note left absolutely empty is not kept, even an existing one that was cleared', async ({ page }) => {
  await fresh(page)
  await page.getByTestId('take-note').click()
  await page.getByTestId('editor-back').click()
  await expect(page.getByText('Empty note discarded')).toBeVisible()
  await expect(page.getByTestId('note-card')).toHaveCount(0)

  await seed(page, [{ id: 'e', title: 'Scratch', body: 'temp' }])
  await card(page, 'Scratch').click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('editor-title').fill('')
  await page.getByTestId('editor-body').fill('')
  await page.getByTestId('editor-back').click()
  await page.getByTestId('unsaved-save').click()
  await expect(page.getByTestId('note-card')).toHaveCount(0)
})
