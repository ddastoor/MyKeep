import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

/** Tiny valid 1x1 terracotta PNG for mocked web image thumbnails & downloads. */
const TINY_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
)

async function mockGeminiAndImages(page: Page, replies: unknown[]) {
  const sent: any[] = []
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') {
      await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } })
      return
    }
    sent.push(req.postDataJSON())
    await route.fulfill({ json: replies.shift() ?? { candidates: [{ content: { parts: [{ text: 'OK' }] } }] } })
  })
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
        page_count: 1,
        results: [
          {
            id: 'ov-xm5-1',
            title: 'Sony WH-1000XM5 Studio Side View',
            url: 'https://api.openverse.org/v1/images/ov-xm5-1/thumb/',
            thumbnail: 'https://api.openverse.org/v1/images/ov-xm5-1/thumb/',
            foreign_landing_url: 'https://flickr.com/photos/xm5-1',
            source: 'flickr',
            width: 1024,
            height: 768,
          },
          {
            id: 'ov-xm5-2',
            title: 'Sony WH-1000XM5 Travel Case',
            url: 'https://api.openverse.org/v1/images/ov-xm5-2/thumb/',
            thumbnail: 'https://api.openverse.org/v1/images/ov-xm5-2/thumb/',
            foreign_landing_url: 'https://flickr.com/photos/xm5-2',
            source: 'flickr',
            width: 900,
            height: 600,
          },
        ],
      }),
    })
  })
  await page.route('https://commons.wikimedia.org/**', async (route) => {
    await route.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*' }, body: JSON.stringify({ query: { pages: {} } }) })
  })
  await page.route('https://en.wikipedia.org/**', async (route) => {
    await route.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*' }, body: JSON.stringify({ query: { pages: {} } }) })
  })
  return sent
}

async function addAiKey(page: Page) {
  await page.goto('./#/ai')
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await page.getByTestId('ai-key').fill('AIzaTestKey1234567890')
  await page.getByTestId('ai-test').click()
  await expect(page.getByTestId('ai-test-result')).toContainText('The key works')
  await page.getByTestId('ai-new-password').fill('secret123')
  await page.getByTestId('ai-new-password2').fill('secret123')
  await page.getByTestId('ai-save').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()
}

test('v1.69 Settings note font size & boldness sliders apply to note cards and editor and persist @visual', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Typography Test Note', 'Readable editorial paper text with **bold** emphasis.')

  // Measure default Home card body font size
  await expect(card(page, 'Typography Test Note')).toBeVisible()
  const baseCardPx = await card(page, 'Typography Test Note').locator('.card-body').evaluate((el) => parseFloat(getComputedStyle(el).fontSize))

  await page.goto('./#/settings')
  await expect(page.getByTestId('appearance-panel')).toBeVisible()
  await expect(page.getByTestId('font-scale-value')).toHaveText('100%')
  await expect(page.getByTestId('font-weight-value')).toHaveText('Normal')
  await expect(page.getByTestId('typography-reset')).toBeDisabled()

  await page.getByTestId('font-scale-slider').fill('1.35')
  await page.getByTestId('font-weight-slider').fill('600')
  await expect(page.getByTestId('font-scale-value')).toHaveText('135%')
  await expect(page.getByTestId('font-weight-value')).toHaveText('Semi-bold')
  await expect(page.getByTestId('typography-reset')).toBeEnabled()

  await settle(page)
  await checkLayout(page, 'v169-settings-typography')
  await shot(page, info, 'v169-settings-typography')

  // Reload to confirm persistence on this device
  await page.reload()
  await expect(page.getByTestId('font-scale-value')).toHaveText('135%')
  await expect(page.getByTestId('font-weight-value')).toHaveText('Semi-bold')

  // Return to Home and verify card preview scaled up & bolded
  await page.goto('./#/notes')
  await expect(card(page, 'Typography Test Note')).toBeVisible()
  const scaledCard = await card(page, 'Typography Test Note').locator('.card-body').evaluate((el) => ({
    size: parseFloat(getComputedStyle(el).fontSize),
    weight: Number(getComputedStyle(el).fontWeight),
  }))
  expect(scaledCard.size).toBeGreaterThan(baseCardPx + 3)
  expect(scaledCard.weight).toBe(600)

  // Open note in READ mode and verify body scaled up & bolded
  await card(page, 'Typography Test Note').click()
  await expect(page.getByTestId('read-body')).toBeVisible()
  const readStyle = await page.getByTestId('read-body').locator('.md').evaluate((el) => ({
    size: parseFloat(getComputedStyle(el).fontSize),
    weight: Number(getComputedStyle(el).fontWeight),
  }))
  expect(readStyle.size).toBeGreaterThan(20)
  expect(readStyle.weight).toBe(600)

  // Reset to default restores 100% / Normal
  await page.goto('./#/settings')
  await page.getByTestId('typography-reset').click()
  await expect(page.getByTestId('font-scale-value')).toHaveText('100%')
  await expect(page.getByTestId('font-weight-value')).toHaveText('Normal')
})

test('v1.69 In-note search works in BOTH READ and EDIT modes (with inline highlights & cycling) @visual', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(
    page,
    'Goa Trip Itinerary',
    '## Day One\nArrive in Goa and check into Baga hotel.\n\n## Day Two\nExplore North Goa beaches and Aguada Fort.',
  )
  await card(page, 'Goa Trip Itinerary').click()
  await expect(page.getByTestId('mode-read')).toHaveAttribute('aria-pressed', 'true')

  // Top-bar Find icon is visible on ALL viewports (including 320px small-phone!)
  await expect(page.getByTestId('editor-find')).toBeVisible()
  await page.getByTestId('editor-find').click()
  await expect(page.getByTestId('find-bar')).toBeVisible()

  await page.getByTestId('find-input').fill('Goa')
  await expect(page.getByTestId('find-count')).toHaveText('1 of 3')
  await expect(page.getByTestId('find-readonly-hint')).toBeVisible()
  await expect(page.locator('mark.find-hit')).toHaveCount(3)
  await expect(page.locator('mark.find-hit.active[data-find-active="true"]')).toHaveCount(1)

  // Advance to next match and confirm active highlight moves
  await page.getByTestId('find-next').click()
  await expect(page.getByTestId('find-count')).toHaveText('2 of 3')
  await expect(page.locator('[data-find-hit="1"][data-find-active="true"]')).toBeVisible()

  // Whole-word and case-sensitive options work in READ mode
  await page.getByTestId('find-input').fill('goa')
  await expect(page.getByTestId('find-count')).toHaveText('1 of 3')
  await page.getByTestId('find-case').check()
  await expect(page.getByTestId('find-count')).toHaveText('No matches')
  await page.getByTestId('find-case').uncheck()
  await page.getByTestId('find-input').fill('Goa')
  await expect(page.getByTestId('find-count')).toHaveText('1 of 3')

  await settle(page)
  await checkLayout(page, 'v169-find-read-mode')
  await shot(page, info, 'v169-find-read-mode')

  // Switch to EDIT mode (Rich Text) — search bar stays functional, highlights active block, Replace appears!
  await page.getByTestId('mode-edit').click()
  await expect(page.getByTestId('replace-input')).toBeVisible()
  await page.getByTestId('find-next').click()
  await expect(page.getByTestId('find-count')).toHaveText('2 of 3')
  await expect(page.locator('.rich-block[data-find-active-block="true"]')).toHaveCount(1)

  await page.getByTestId('replace-input').fill('South Goa')
  await page.getByTestId('replace-all').click()
  await expect(page.getByTestId('editor-title')).toHaveValue('South Goa Trip Itinerary')
  await page.getByTestId('mode-read').click()
  await expect(page.getByTestId('read-body')).toContainText('South Goa beaches')
})

test('v1.69 Deeper Insights optional web images + duplicate-free refresh + Reset history @visual', async ({ page }, info) => {
  await fresh(page)

  const deepPayload = {
    summary: 'Sony WH-1000XM5 wireless ANC headphones with 30-hour battery life.',
    kind: 'product',
    facts: [{ label: 'Battery', value: 'Up to 30 hours with ANC' }],
    links: [{ title: 'Sony Support', url: 'https://www.sony.com/xm5', why: 'official manual' }],
    suggestions: [{ text: 'Check latest firmware update', type: 'tip', value: null, at: null, id: null }],
    related: [],
    tags: ['Headphones'],
    dates: [],
    todos: ['Register warranty online'],
    follow_ups: ['Compare Sony XM5 vs Bose QC Ultra'],
    image_queries: ['Sony WH-1000XM5 headphones'],
  }
  const makeResp = (obj: unknown) => ({
    candidates: [{
      content: { parts: [{ text: '```json\n' + JSON.stringify(obj) + '\n```' }] },
      groundingMetadata: {
        groundingChunks: [{ web: { uri: 'https://www.sony.com/xm5', title: 'sony.com' } }],
      },
    }],
  })
  const sent = await mockGeminiAndImages(page, [makeResp(deepPayload), makeResp(deepPayload), makeResp(deepPayload), makeResp(deepPayload)])
  await addAiKey(page)

  await page.goto('./#/notes')
  await newTextNote(page, 'Sony WH-1000XM5', 'Considering buying these headphones.')
  await card(page, 'Sony WH-1000XM5').click()
  await page.locator('[data-testid="note-insights"] > summary').click()

  // Include web images defaults to OFF; user opts in
  await expect(page.getByTestId('deep-include-images')).not.toBeChecked()
  await page.getByTestId('deep-include-images').check()
  await expect(page.getByTestId('deep-include-images')).toBeChecked()

  // Run Deeper insights -> surfaces facts, tags, todos, AND suggested web images!
  await page.getByTestId('deep-insights-run').click()
  await expect(page.getByTestId('deep-facts')).toContainText('Up to 30 hours with ANC')
  await expect(page.getByTestId('deep-images-section')).toBeVisible()
  await expect(page.getByTestId('deep-image-tile-0')).toBeVisible()
  await page.getByTestId('deep-images-section').scrollIntoViewIfNeeded()

  await settle(page)
  await checkLayout(page, 'v169-deep-images')
  await shot(page, info, 'v169-deep-images')

  // Add first suggested web image right into the note
  await page.getByTestId('deep-image-add-0').click()
  await expect(page.getByTestId('deep-image-tile-0')).toContainText('Added')
  await expect(page.locator('.attachments img')).toHaveCount(1)

  // Refresh with identical model payload: prompt includes PREVIOUSLY SUGGESTED & zero duplicates are shown!
  await page.getByTestId('deep-insights-refresh').click()
  await expect(page.getByTestId('deep-all-seen-notice')).toBeVisible()
  await expect(page.getByTestId('deep-facts')).toHaveCount(0)
  await expect(page.getByTestId('deep-images-section')).toHaveCount(0)
  expect(JSON.stringify(sent[sent.length - 1])).toContain('PREVIOUSLY SUGGESTED')

  // Clear visible thread: Reset history stays visible because history survives Clear!
  await page.getByTestId('deep-thread-clear').click()
  await expect(page.getByTestId('deep-reset-history')).toBeVisible()

  // Reset history -> re-running Deeper insights gets fresh results again
  await page.getByTestId('deep-reset-history').click()
  await expect(page.getByTestId('deep-reset-history')).toHaveCount(0)
  await page.getByTestId('deep-insights-run').click()
  await expect(page.getByTestId('deep-facts')).toContainText('Up to 30 hours with ANC')
  await expect(page.getByTestId('deep-images-section')).toBeVisible()
})

test('v1.69 Keyword-free merge selection (Pick notes tab + Home Select to merge) & pull-to-sync signed-out toast @visual', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Flights to Lisbon', 'TAP Portugal flight 420')
  await newTextNote(page, 'Lisbon Food Spots', 'Pasteis de Belem and Time Out Market')
  await newTextNote(page, 'Dentist Appointment', 'Thursday at 4pm')

  // 1. Mobile browser overscroll-behavior-y is contained so pull-to-sync isn't hijacked by page reload
  const overscrollBody = await page.evaluate(() => getComputedStyle(document.body).overscrollBehaviorY)
  expect(overscrollBody).toBe('contain')

  // Touch pull-to-sync on Home (from the notes grid AND from the top header bar) shows Drive sign-in toast when signed out
  await page.evaluate(() => {
    const target = document.querySelector('[data-testid="note-grid"]')?.parentElement
    if (!target) return
    const makeTouch = (y: number) => new Touch({ identifier: 1, target, clientX: 160, clientY: y, pageX: 160, pageY: y })
    target.dispatchEvent(new TouchEvent('touchstart', { bubbles: true, cancelable: true, touches: [makeTouch(100)], targetTouches: [makeTouch(100)], changedTouches: [makeTouch(100)] }))
    target.dispatchEvent(new TouchEvent('touchmove', { bubbles: true, cancelable: true, touches: [makeTouch(260)], targetTouches: [makeTouch(260)], changedTouches: [makeTouch(260)] }))
    target.dispatchEvent(new TouchEvent('touchend', { bubbles: true, cancelable: true, touches: [], targetTouches: [], changedTouches: [makeTouch(260)] }))
  })
  await expect(page.locator('.toast')).toContainText('Sign in to Google Drive to sync')
  await page.locator('.toast button[aria-label="Dismiss"]').first().click()

  // Swiping down directly on the sticky .topbar header also triggers pull-to-sync cleanly!
  await page.evaluate(() => {
    const bar = document.querySelector('.topbar')
    if (!bar) return
    const makeTouch = (y: number) => new Touch({ identifier: 2, target: bar, clientX: 160, clientY: y, pageX: 160, pageY: y })
    bar.dispatchEvent(new TouchEvent('touchstart', { bubbles: true, cancelable: true, touches: [makeTouch(20)], targetTouches: [makeTouch(20)], changedTouches: [makeTouch(20)] }))
    bar.dispatchEvent(new TouchEvent('touchmove', { bubbles: true, cancelable: true, touches: [makeTouch(180)], targetTouches: [makeTouch(180)], changedTouches: [makeTouch(180)] }))
    bar.dispatchEvent(new TouchEvent('touchend', { bubbles: true, cancelable: true, touches: [], targetTouches: [], changedTouches: [makeTouch(180)] }))
  })
  await expect(page.locator('.toast')).toContainText('Sign in to Google Drive to sync')

  // 2. Home "Select to merge" enters selection mode with 1 tap (no long-press!) and exposes direct Merge button
  await page.getByTestId('home-select-merge').click()
  await expect(page.getByTestId('selection-bar')).toContainText('Tap 2+ notes to merge')
  await card(page, 'Flights to Lisbon').click()
  await card(page, 'Lisbon Food Spots').click()
  await expect(page.getByTestId('selbar-merge')).toBeVisible()
  // Cancel selection so we can also test the Pick notes tab in Duplicates & merges
  await page.locator('[data-testid="selection-bar"] button[aria-label="Cancel selection"]').click()

  // 3. Duplicates & merges -> 3rd "Pick notes" tab lets user browse & tick notes with ZERO keyword search!
  await page.goto('./#/duplicates')
  await page.getByTestId('pick-merge-tab').click()
  await expect(page.getByTestId('pick-merge-list')).toBeVisible()
  await expect(page.getByTestId('pick-merge-row')).toHaveCount(3)
  await expect(page.getByTestId('pick-merge-button')).toBeDisabled()

  await page.getByTestId('pick-merge-row').filter({ hasText: 'Flights to Lisbon' }).click()
  await page.getByTestId('pick-merge-row').filter({ hasText: 'Lisbon Food Spots' }).click()
  await expect(page.getByTestId('pick-merge-button')).toBeEnabled()
  await expect(page.getByTestId('pick-merge-button')).toContainText('Merge 2')

  await settle(page)
  await checkLayout(page, 'v169-pick-merge-tab')
  await shot(page, info, 'v169-pick-merge-tab')

  await page.getByTestId('pick-merge-button').click()
  await expect(page.getByTestId('merge-dialog')).toBeVisible()
  await page.getByTestId('merge-title').fill('Complete Lisbon Trip')
  await page.getByTestId('merge-confirm').click()

  // Merged note opens containing both notes' text!
  await expect(page.getByTestId('read-title')).toHaveText('Complete Lisbon Trip')
  await expect(page.getByTestId('read-body')).toContainText('TAP Portugal flight 420')
  await expect(page.getByTestId('read-body')).toContainText('Pasteis de Belem')
})
