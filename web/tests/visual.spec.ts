import { expect, test } from '@playwright/test'
import { card, fresh, pngBuffer, shot } from './helpers'

// The visual tour: every main screen on every screen size, with layout checks on each.
// Screenshots land in screenshots/<project>/ and are uploaded by CI.

const LONG = 'A very long note title that should wrap gracefully across several lines without clipping'
const BODY = '# Meeting notes\n**Attendees:** Priya, Marco, Sam, Lee\n\n- Ship the editorial redesign before the holidays\n- Review https://example.com/a/really/long/url/that/has/no/spaces/at/all/and/keeps/going/forever\n- [ ] Follow up with [[Groceries]]\n\n`inline code` and a > quote\n\n```\nconst wide = "a code block that is much wider than a phone screen and must scroll inside itself"\n```\n\n' + 'Paragraph: Lorem ipsum dolor sit amet, consectetur adipiscing elit. '.repeat(6)

async function seed(page: import('@playwright/test').Page) {
  await page.evaluate(async ({ LONG, BODY }) => {
    const now = Date.now()
    const base = { title: '', body: '', noteType: 'TEXT', colorKey: 'DEFAULT', isPinned: false, isArchived: false, isTrashed: false, isLocked: false, reminderTimeMillis: null, locationName: null, locationAddress: null, locationLat: null, locationLng: null, locationRadiusMeters: 150, isGeofenceActive: false, sourceFingerprint: null, recurrenceRule: null, nextResetAt: null, lastResetAt: null, lastOpenedAt: 0, sensitiveKey: null, sourceUrl: null, sourceLabel: null, checklist: [], tagIds: [], attachments: [] }
    const notes = [
      { ...base, id: 'n-long', title: LONG, body: BODY, colorKey: 'YELLOW', tagIds: ['t1', 't2'], reminderTimeMillis: now + 86_400_000, createdAt: now - 1000, updatedAt: now },
      { ...base, id: 'n-pin', title: 'Pinned: Travel checklist', noteType: 'CHECKLIST', isPinned: true, colorKey: 'TEAL', createdAt: now - 5000, updatedAt: now - 5000, recurrenceRule: 'WEEKLY:7',
        checklist: ['Passport', 'Charger', 'Adapters for every country we are visiting this winter', 'Sunscreen'].map((t, i) => ({ id: 'c' + i, text: t, isChecked: i === 1, sortOrder: i, indentLevel: i === 2 ? 1 : 0 })) },
      { ...base, id: 'n-img', title: 'Gift ideas', body: 'Ceramic mug\nFilm camera', colorKey: 'CORAL', createdAt: now - 9000, updatedAt: now - 9000,
        attachments: [{ id: 'img1', type: 'IMAGE', caption: 'mug.png', mimeType: 'image/png', durationMs: 0, createdAt: now, transcript: '' }, { id: 'v1', type: 'VOICE', caption: 'Voice Recording', mimeType: 'audio/webm', durationMs: 42000, createdAt: now, transcript: 'remember the blue one' }],
        locationName: 'Trader Joe\'s', locationLat: 37.77, locationLng: -122.41 },
      { ...base, id: 'n-locked', title: 'mkv1:AAAA', body: 'mkv1:BBBB', isLocked: true, createdAt: now - 20000, updatedAt: now - 20000 },
      ...Array.from({ length: 12 }, (_, i) => ({ ...base, id: 'n' + i, title: i % 3 ? `Note ${i}` : '', body: `Body text for note ${i}. ` + 'More words here. '.repeat(i % 5), colorKey: ['DEFAULT', 'GREEN', 'BLUE', 'PURPLE', 'GRAY', 'ORANGE'][i % 6], tagIds: i % 4 === 0 ? ['t1'] : [], createdAt: now - 100000 * (i + 1), updatedAt: now - 100000 * (i + 1) })),
    ]
    const tags = [
      { id: 't1', name: 'Q4 Launch', parentId: null, colorHex: 0xffc2593f, createdAt: now },
      { id: 't2', name: 'Ideas with a long tag name', parentId: 't1', colorHex: 0xff3e6b5c, createdAt: now },
    ]
    const req = indexedDB.open('mykeep')
    const db: IDBDatabase = await new Promise((r) => { req.onsuccess = () => r(req.result) })
    const tx = db.transaction(['notes', 'tags', 'blobs'], 'readwrite')
    notes.forEach((n) => tx.objectStore('notes').put(n))
    tags.forEach((t) => tx.objectStore('tags').put(t))
    await new Promise((r) => { tx.oncomplete = r })
  }, { LONG, BODY })
  const png = pngBuffer().toString('base64')
  await page.evaluate(async (b64) => {
    const bytes = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))
    const req = indexedDB.open('mykeep')
    const db: IDBDatabase = await new Promise((r) => { req.onsuccess = () => r(req.result) })
    const tx = db.transaction('blobs', 'readwrite')
    tx.objectStore('blobs').put(new Blob([bytes], { type: 'image/png' }), 'img1')
    await new Promise((r) => { tx.oncomplete = r })
  }, png)
  const errors: string[] = []
  page.on('pageerror', (e) => errors.push(e.message))
  await page.reload()
  await page.waitForTimeout(500)
  expect(errors).toEqual([])
  await expect(page.getByTestId('note-card').first()).toBeVisible()
}

test('visual tour @visual', async ({ page }, info) => {
  await page.goto('./')
  await expect(page.getByTestId('sign-in-screen')).toBeVisible()
  await shot(page, info, '00_sign_in')
  await fresh(page)
  await shot(page, info, '00_empty')
  await seed(page)
  await shot(page, info, '01_home_grid')

  const wide = (page.viewportSize()?.width ?? 0) >= 840
  if (!wide) {
    await page.getByTestId('menu-button').click()
    await shot(page, info, '02_drawer')
    await page.locator('.scrim').click({ position: { x: (page.viewportSize()!.width) - 10, y: 10 } })
  }
  await page.getByRole('button', { name: 'Switch to list view' }).click()
  await shot(page, info, '03_home_list')
  await page.getByRole('button', { name: 'Switch to grid view' }).click()

  // Chips scroll sideways on small screens instead of spilling off the page.
  const chips = page.locator('.chips').first()
  await chips.evaluate((el) => el.scrollTo({ left: el.scrollWidth }))
  await shot(page, info, '04_chips_scrolled')
  await chips.evaluate((el) => el.scrollTo({ left: 0 }))

  await card(page, 'Pinned: Travel').getByRole('button', { name: 'Select note' }).click()
  await card(page, 'Gift ideas').getByRole('button', { name: 'Select note' }).click()
  await shot(page, info, '05_selection')
  await page.getByRole('button', { name: 'Cancel selection' }).click()

  await card(page, LONG.slice(0, 30)).click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await shot(page, info, '10_long_note_read')
  await page.locator('.editor-scroll').evaluate((el) => el.scrollTo({ top: el.scrollHeight }))
  await shot(page, info, '11_long_note_read_bottom')
  await page.getByTestId('mode-edit').click()
  await shot(page, info, '12_long_note_edit')
  await page.getByTestId('editor-more').click()
  await shot(page, info, '13_note_menu')
  await page.keyboard.press('Escape')
  await page.getByTestId('tool-color').click()
  await shot(page, info, '14_color_dialog')
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: 'Time reminder' }).click()
  await shot(page, info, '15_reminder_dialog')
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: 'Location reminder' }).click()
  await shot(page, info, '16_location_dialog')
  await page.keyboard.press('Escape')
  await page.getByTestId('tool-tags').click()
  await shot(page, info, '17_tags_dialog')
  await page.keyboard.press('Escape')
  await page.getByTestId('tool-drawing').click()
  await shot(page, info, '18_drawing')
  await page.keyboard.press('Escape')
  await page.getByTestId('tool-voice').click()
  await shot(page, info, '19_voice')
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: 'Version history' }).click()
  await shot(page, info, '20_history')
  await page.keyboard.press('Escape')
  await page.getByTestId('editor-back').click()

  await card(page, 'Pinned: Travel').click()
  await shot(page, info, '30_checklist_read')
  await page.getByTestId('mode-edit').click()
  await shot(page, info, '31_checklist_edit')
  await page.getByTestId('editor-back').click()

  await card(page, 'Gift ideas').click()
  await shot(page, info, '32_media_note')
  await page.getByTestId('attachment-image').locator('button').first().click()
  await shot(page, info, '33_image_viewer')
  await page.keyboard.press('Escape')
  await page.getByTestId('editor-back').click()

  await page.getByTestId('note-card').filter({ hasText: 'Locked note' }).click()
  await shot(page, info, '34_vault_pin')
  await page.keyboard.press('Escape')

  for (const [route, name] of [['reminders', '40_reminders'], ['tags', '41_tags'], ['tag/t1', '42_tag_view'], ['archive', '43_archive'], ['trash', '44_trash'], ['import', '45_import'], ['sync', '46_sync'], ['templates', '47_templates'], ['vault', '48_vault'], ['timeline', '49_timeline'], ['duplicates', '50_duplicates'], ['settings', '51_settings'], ['shared', '56_shared_lists']] as const) {
    await page.goto(`./#/${route}`)
    await expect(page.locator('main')).toBeVisible()
    await shot(page, info, name)
  }
  await page.goto('./#/duplicates')
  await page.getByTestId('merge-suggestions-tab').click()
  await shot(page, info, '52_merge_suggestions')
  if ((await page.getByTestId('merge-suggestion-button').count()) > 0) {
    await page.getByTestId('merge-suggestion-button').first().click()
    await shot(page, info, '53_merge_dialog')
    await page.keyboard.press('Escape')
  }
  await page.goto('./#/gemini')
  await shot(page, info, '54_ask_gemini')
  await page.getByTestId('gemini-reply').fill('```mykeep\n{"mykeep":1,"summary":"Pulled out 2 to-dos","update":[],"create":[{"title":"To-dos","items":[{"text":"Call the bank (Bank)","done":false},{"text":"Book flights (Trip)","done":true}]}],"archive":[]}\n```')
  await page.getByTestId('gemini-review-button').click()
  await shot(page, info, '55_gemini_review')
})
