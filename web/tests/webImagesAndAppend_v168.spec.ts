import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

/** Tiny valid 1x1 terracotta PNG for mocked web image thumbnails & downloads. */
const TINY_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
)

async function mockWebImageApis(page: Page) {
  await page.route('https://api.openverse.org/**', async (route) => {
    const url = route.request().url()
    if (url.includes('/thumb/')) {
      await route.fulfill({ status: 200, contentType: 'image/png', body: TINY_PNG, headers: { 'access-control-allow-origin': '*' } })
      return
    }
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      headers: { 'access-control-allow-origin': '*' },
      body: JSON.stringify({
        page_count: 2,
        results: [
          {
            id: 'ov1',
            title: 'Sunset over Baga Beach',
            url: 'https://api.openverse.org/v1/images/ov1/thumb/',
            thumbnail: 'https://api.openverse.org/v1/images/ov1/thumb/',
            foreign_landing_url: 'https://flickr.com/photos/ov1',
            source: 'flickr',
            width: 1024,
            height: 768,
          },
          {
            id: 'ov2',
            title: 'Palm Trees in North Goa',
            url: 'https://api.openverse.org/v1/images/ov2/thumb/',
            thumbnail: 'https://api.openverse.org/v1/images/ov2/thumb/',
            foreign_landing_url: 'https://flickr.com/photos/ov2',
            source: 'flickr',
            width: 1200,
            height: 800,
          },
        ],
      }),
    })
  })
  await page.route('https://commons.wikimedia.org/**', async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      headers: { 'access-control-allow-origin': '*' },
      body: JSON.stringify({
        query: {
          pages: {
            '42': {
              pageid: 42,
              title: 'File:Aguada_Fort_Goa.jpg',
              index: 1,
              imageinfo: [{
                url: 'https://api.openverse.org/v1/images/wm42/thumb/',
                thumburl: 'https://api.openverse.org/v1/images/wm42/thumb/',
                mime: 'image/jpeg',
                width: 900,
                height: 600,
              }],
            },
          },
        },
      }),
    })
  })
  await page.route('https://google.serper.dev/images', async (route) => {
    const key = route.request().headers()['x-api-key']
    if (key !== 'serper-test-key') {
      await route.fulfill({ status: 403, body: 'invalid key' })
      return
    }
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      headers: { 'access-control-allow-origin': '*' },
      body: JSON.stringify({
        images: [
          {
            title: 'Sony WH-1000XM5 Midnight Blue',
            imageUrl: 'https://api.openverse.org/v1/images/g1/thumb/',
            thumbnailUrl: 'https://api.openverse.org/v1/images/g1/thumb/',
            source: 'Sony',
            link: 'https://sony.com/xm5',
            imageWidth: 1200,
            imageHeight: 900,
          },
        ],
      }),
    })
  })
}

test('Web Image Search & Sticky Append-to-Existing-Note work end-to-end across Home bar and Editor toolbar @visual', async ({ page }, info) => {
  await fresh(page)
  await mockWebImageApis(page)

  // Seed active, checklist, and archived notes.
  await newTextNote(page, 'Goa Trip Plan', 'Flights booked for Friday.')
  await newTextNote(page, 'Old Trip 2023', 'Archived memories')
  await card(page, 'Old Trip 2023').click()
  await page.getByTestId('editor-more').click()
  await page.getByRole('menuitem', { name: 'Archive' }).click()
  await settle(page)

  // 1. Bottom bar defaults to "New note" + "Append to existing…"
  await expect(page.getByTestId('capture-target-new')).toBeVisible()
  await page.getByTestId('capture-pick-existing').click()
  await expect(page.getByTestId('existing-note-picker')).toBeVisible()

  // Archived note is hidden by default until "Include archived" is ticked!
  await expect(page.getByTestId('existing-note-list')).toContainText('Goa Trip Plan')
  await expect(page.getByTestId('existing-note-list')).not.toContainText('Old Trip 2023')
  await page.getByTestId('existing-note-include-archived').check()
  await expect(page.getByTestId('existing-note-list')).toContainText('Old Trip 2023')
  await page.getByTestId('existing-note-search').fill('Goa')
  await expect(page.getByTestId('existing-note-list')).toContainText('Goa Trip Plan')
  await expect(page.getByTestId('existing-note-list')).not.toContainText('Old Trip 2023')

  await checkLayout(page, 'existing_note_picker')
  await shot(page, info, 'existing_note_picker')

  // Pin "Goa Trip Plan" as the sticky capture target.
  await page.getByTestId('existing-note-list').getByRole('option', { name: /Goa Trip Plan/ }).click()
  await expect(page.getByTestId('capture-target-pill')).toContainText('Adding to: Goa Trip Plan')
  await checkLayout(page, 'capture_bar_pinned_target')
  await shot(page, info, 'capture_bar_pinned_target')

  // 2. Append Text via "Take a note…" -> mini-composer -> immediately opens note with appended text!
  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('quick-append-text-dialog')).toBeVisible()
  await page.getByTestId('quick-append-text-input').fill('Confirm sunset cruise near Baga.')
  await page.getByTestId('quick-append-text-submit').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-body')).toContainText('Flights booked for Friday.')
  await expect(page.getByTestId('read-body')).toContainText('Confirm sunset cruise near Baga.')
  await page.getByTestId('editor-back').click()

  // Sticky check: "Goa Trip Plan" STAYS PINNED after appending!
  await expect(page.getByTestId('capture-target-pill')).toContainText('Adding to: Goa Trip Plan')

  // 3. Append Checklist items to the Text note -> cleanly appended as "- [ ]" tasks!
  await page.getByTestId('new-checklist').click()
  await expect(page.getByTestId('quick-append-checklist-dialog')).toBeVisible()
  await page.getByTestId('quick-append-checklist-input').fill('Pack sunglasses\nPrint boarding pass')
  await page.getByTestId('quick-append-checklist-submit').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-body')).toContainText('Pack sunglasses')
  await expect(page.getByTestId('read-body')).toContainText('Print boarding pass')

  // 4. Inside an open note's editor toolbar, tap Search web images -> search Free web -> multi-select 2 images -> attach!
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('tool-web-images').click()
  await expect(page.getByTestId('web-image-dialog')).toBeVisible()
  await page.getByTestId('web-image-query').fill('Goa beach')
  await page.getByTestId('web-image-search-btn').click()
  await expect(page.getByTestId('web-image-grid')).toBeVisible()
  await page.getByTestId('web-image-tile-0').click()
  await page.getByTestId('web-image-tile-1').click()
  await expect(page.getByTestId('web-image-submit')).toContainText('Add 2 images')
  await checkLayout(page, 'web_image_search_dialog')
  await shot(page, info, 'web_image_search_dialog')
  await page.getByTestId('web-image-submit').click()
  await expect(page.getByTestId('web-image-dialog')).toHaveCount(0)
  await expect(page.locator('[data-testid="note-editor"] .attachments img')).toHaveCount(2)
  await page.getByTestId('mode-read').click()
  await page.getByTestId('editor-back').click()

  // 5. Unpin via × -> returns to "New note" mode!
  await page.getByTestId('capture-target-clear').click()
  await expect(page.getByTestId('capture-target-new')).toBeVisible()

  // 6. From Home in New-note mode: open Web Image Search via + menu -> configure optional Google Images key ->
  //    select result -> use in-dialog "Add to existing note…" -> pick Goa Trip Plan -> attaches as 3rd image!
  await page.getByTestId('fab').click()
  await page.getByTestId('fab-web-images').click()
  await expect(page.getByTestId('web-image-dialog')).toBeVisible()
  await page.getByTestId('web-image-key-toggle').click()
  await page.getByTestId('web-image-key-input').fill('serper-test-key')
  await page.getByTestId('web-image-key-save').click()
  await page.getByTestId('web-image-query').fill('Sony WH-1000XM5')
  await page.getByTestId('web-image-search-btn').click()
  await expect(page.getByTestId('web-image-tile-0')).toContainText('Sony WH-1000XM5 Midnight Blue')
  await page.getByTestId('web-image-tile-0').click()
  await page.getByTestId('web-image-add-existing').click()
  await expect(page.getByTestId('existing-note-picker')).toBeVisible()
  await page.getByTestId('existing-note-list').getByRole('option', { name: /Goa Trip Plan/ }).click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.locator('[data-testid="note-editor"] .attachments img')).toHaveCount(3)
})

test('In-dialog "Add to existing note…" on Sketch and appending text to a Checklist note', async ({ page }) => {
  await fresh(page)

  // Create an existing Checklist note.
  await page.getByTestId('new-checklist').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Shopping List')
  await page.locator('.cl-item textarea').first().fill('Milk')
  await page.getByTestId('mode-read').click()
  await page.getByTestId('editor-back').click()

  // Pin Shopping List and append Text -> adds visible unchecked checklist items!
  await page.getByTestId('capture-pick-existing').click()
  await page.getByTestId('existing-note-list').getByRole('option', { name: /Shopping List/ }).click()
  await page.getByTestId('take-note').click()
  await page.getByTestId('quick-append-text-input').fill('Eggs\nBread')
  await page.getByTestId('quick-append-text-submit').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('checklist')).toContainText('Milk')
  await expect(page.getByTestId('checklist')).toContainText('Eggs')
  await expect(page.getByTestId('checklist')).toContainText('Bread')
  await page.getByTestId('editor-back').click()
  await page.getByTestId('capture-target-clear').click()

  // Draw a sketch in New-note mode, then tap "Add to existing note…" inside DrawingDialog!
  await page.getByRole('button', { name: 'New drawing note' }).click()
  await expect(page.getByTestId('drawing-dialog')).toBeVisible()
  const canvas = page.getByTestId('drawing-canvas')
  const box = (await canvas.boundingBox())!
  await page.mouse.move(box.x + 20, box.y + 20)
  await page.mouse.down()
  await page.mouse.move(box.x + 120, box.y + 80)
  await page.mouse.up()
  await page.getByTestId('drawing-save-existing').click()
  await expect(page.getByTestId('existing-note-picker')).toBeVisible()
  await page.getByTestId('existing-note-list').getByRole('option', { name: /Shopping List/ }).click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.locator('[data-testid="note-editor"] .attachments img')).toHaveCount(1)
  await page.getByTestId('editor-back').click()
  // Only Shopping List exists — no stray blank sketch note created!
  await expect(page.getByTestId('note-card')).toHaveCount(1)
})
