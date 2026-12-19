import { expect, test, type Page } from '@playwright/test'
import { card, fresh, shot } from './helpers'

// Organising and list power features: sub-checklists, prices and totals, the Kanban board, smart
// folders, color rules, packing lists, shopping mode, nag mode, the week view and trash auto-empty.

async function seed(page: Page) {
  await page.evaluate(async () => {
    const now = Date.now()
    const base = { title: '', body: '', noteType: 'TEXT', colorKey: 'DEFAULT', isPinned: false, isArchived: false, isTrashed: false, isLocked: false, reminderTimeMillis: null, locationName: null, locationAddress: null, locationLat: null, locationLng: null, locationRadiusMeters: 150, isGeofenceActive: false, sourceFingerprint: null, recurrenceRule: null, nextResetAt: null, lastResetAt: null, lastOpenedAt: 0, sensitiveKey: null, sourceUrl: null, sourceLabel: null, whenDone: null, expiresAt: null, doneAt: null, destructAt: null, checklist: [], tagIds: [], attachments: [] }
    const item = (id: string, text: string, i: number, indentLevel = 0, isChecked = false) => ({ id, text, isChecked, sortOrder: i, indentLevel })
    const notes = [
      { ...base, id: 'shop', title: 'Market run', noteType: 'CHECKLIST', createdAt: now, updatedAt: now,
        checklist: [item('f', 'Fruit', 0), item('m', '2 x Mangoes @ $3', 1, 1), item('b', 'Bananas $1.50', 2, 1), item('r', 'Pay rent on friday', 3)] },
      { ...base, id: 'urgent', title: 'Call the plumber', body: 'This is URGENT', createdAt: now - 1000, updatedAt: now - 1000 },
      { ...base, id: 'bill', title: 'Electricity bill', tagIds: ['bills'], reminderTimeMillis: now + 3 * 3_600_000, createdAt: now - 2000, updatedAt: now - 2000 },
      { ...base, id: 'old-trash', title: 'Old scribble', isTrashed: true, trashedAt: now - 31 * 86_400_000, createdAt: now - 40 * 86_400_000, updatedAt: now - 31 * 86_400_000 },
    ]
    const tags = [{ id: 'bills', name: 'Bills', parentId: null, colorHex: 0xffc2593f, createdAt: now }]
    const req = indexedDB.open('mykeep')
    const db: IDBDatabase = await new Promise((r) => { req.onsuccess = () => r(req.result) })
    const tx = db.transaction(['notes', 'tags'], 'readwrite')
    notes.forEach((n) => tx.objectStore('notes').put(n))
    tags.forEach((t) => tx.objectStore('tags').put(t))
    await new Promise((r) => { tx.oncomplete = r })
  })
  await page.reload()
  await expect(card(page, 'Market run')).toBeVisible()
}

async function openOrganise(page: Page, tab: string) {
  await page.goto(`./#/organise/${tab}`)
  await expect(page.getByRole('heading', { name: 'Organise & lists' })).toBeVisible()
}

test('sub-checklists cascade and prices add up', async ({ page }) => {
  await fresh(page)
  await seed(page)
  await card(page, 'Market run').click()
  await expect(page.getByTestId('checklist-totals')).toContainText('Total $7.50')
  await page.getByTestId('editor').or(page.getByTestId('note-editor')).getByRole('button', { name: /EDIT/i }).first().click().catch(() => undefined)
  await page.getByLabel('Done: Fruit').check()
  await expect(page.getByLabel('Done: 2 x Mangoes @ $3')).toBeChecked()
  await expect(page.getByLabel('Done: Bananas $1.50')).toBeChecked()
  await expect(page.getByTestId('checklist-totals')).toContainText('In cart $7.50')
  await page.getByLabel('Done: Bananas $1.50').uncheck()
  await expect(page.getByLabel('Done: Fruit')).not.toBeChecked()
})

test('kanban board moves a list to Done', async ({ page }) => {
  await fresh(page)
  await seed(page)
  await openOrganise(page, 'board')
  await expect(page.getByTestId('kanban-todo').getByTestId('kanban-card')).toContainText('Market run')
  await page.getByLabel('Move Market run').selectOption('DONE')
  await expect(page.getByTestId('kanban-done').getByTestId('kanban-card')).toContainText('Market run')
})

test('smart folders, color rules and the week view', async ({ page }) => {
  await fresh(page)
  await seed(page)
  await openOrganise(page, 'folders')
  await page.getByTestId('new-smart-folder').click()
  await page.getByTestId('folder-name').fill('Bills due')
  await page.getByTestId('folder-dialog').getByRole('button', { name: 'Bills' }).click()
  await page.getByTestId('folder-dialog').getByRole('button', { name: 'Have a reminder' }).click()
  await page.getByTestId('folder-save').click()
  await expect(page.getByTestId('smart-folder')).toContainText('Bills due (1)')
  await expect(page.getByTestId('smart-folder').getByTestId('note-card')).toContainText('Electricity bill')

  await page.getByTestId('organise-tab-colors').click()
  await page.getByTestId('color-rule-value').fill('urgent')
  await page.getByTestId('color-rule-add').click()
  await expect(page.getByTestId('color-rule')).toContainText('Says “urgent”')
  await page.goto('./#/notes')
  const bg = await card(page, 'Call the plumber').evaluate((el) => getComputedStyle(el).getPropertyValue('--note-bg').trim())
  expect(bg.toUpperCase()).toBe('#FCEAE6')

  await openOrganise(page, 'week')
  await expect(page.getByTestId('week-day').filter({ hasText: 'Pay rent on friday' })).toHaveCount(1)
})

test('packing list and shopping mode', async ({ page }) => {
  await fresh(page)
  await openOrganise(page, 'packing')
  await page.getByTestId('packing-days').fill('3')
  await page.getByRole('button', { name: 'Hot' }).click()
  await page.getByTestId('packing-create').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('checklist')).toContainText('Underwear x 4')
  await page.getByTestId('editor-more').click()
  await page.getByTestId('menu-power-tools').click()
  await page.getByTestId('tool-shopping').click()
  await expect(page.getByTestId('shopping-mode')).toBeVisible()
  const first = page.getByTestId('shopping-item').first()
  const text = await first.textContent()
  await first.click()
  await expect(page.getByTestId('shopping-item').filter({ hasText: text! })).toHaveCount(0)
  await page.getByTestId('shopping-close').click()
  await expect(page.getByTestId('shopping-mode')).toHaveCount(0)
})

test('nag mode and voice list in the note tools', async ({ page }) => {
  await fresh(page)
  await seed(page)
  await card(page, 'Electricity bill').click()
  await page.getByTestId('editor-more').click()
  await page.getByTestId('menu-power-tools').click()
  await page.getByLabel('Nag mode').check()
  await expect(page.getByLabel('Nag mode')).toBeChecked()
  await page.getByTestId('tool-voice').click()
  await page.getByTestId('voice-list-text').fill('milk, eggs and bread')
  await page.getByTestId('voice-list-add').click()
  await expect(page.getByTestId('checklist-item')).toHaveCount(3)
})

test('trash warns before emptying', async ({ page }) => {
  await fresh(page)
  await seed(page)
  await expect(page.getByText(/in Trash will be deleted tomorrow/)).toBeVisible()
  await openOrganise(page, 'cleanup')
  await expect(page.getByText(/1 due to be deleted after the heads-up/)).toBeVisible()
})

test('organise screens @visual', async ({ page }, info) => {
  await fresh(page)
  await seed(page)
  for (const tab of ['folders', 'board', 'week', 'packing', 'capture', 'cleanup', 'colors']) {
    await openOrganise(page, tab)
    await shot(page, info, `60_organise_${tab}`)
  }
})
