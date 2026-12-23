import zlib from 'node:zlib'
import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

/** Builds a valid, visually crisp solid+accent PNG buffer so previews & lightbox screenshots look real. */
function makeSolidPng(width: number, height: number, rgb: [number, number, number], accent: [number, number, number]): Buffer {
  const crcTable = new Uint32Array(256)
  for (let n = 0; n < 256; n++) {
    let c = n
    for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1)
    crcTable[n] = c >>> 0
  }
  const crc32 = (buf: Buffer) => {
    let c = 0xffffffff
    for (let i = 0; i < buf.length; i++) c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8)
    return (c ^ 0xffffffff) >>> 0
  }
  const chunk = (type: string, data: Buffer) => {
    const t = Buffer.from(type, 'ascii')
    const len = Buffer.alloc(4)
    len.writeUInt32BE(data.length, 0)
    const crc = Buffer.alloc(4)
    crc.writeUInt32BE(crc32(Buffer.concat([t, data])), 0)
    return Buffer.concat([len, t, data, crc])
  }
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  ihdr[8] = 8 // bit depth
  ihdr[9] = 2 // RGB
  const raw = Buffer.alloc(height * (1 + width * 3))
  for (let y = 0; y < height; y++) {
    const rowStart = y * (1 + width * 3)
    raw[rowStart] = 0
    for (let x = 0; x < width; x++) {
      const band = y > height * 0.32 && y < height * 0.68 && x > width * 0.2 && x < width * 0.8
      const [r, g, b] = band ? accent : rgb
      const off = rowStart + 1 + x * 3
      raw[off] = r
      raw[off + 1] = g
      raw[off + 2] = b
    }
  }
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk('IHDR', ihdr),
    chunk('IDAT', zlib.deflateSync(raw)),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

const TERRACOTTA_PNG = makeSolidPng(240, 160, [184, 93, 59], [244, 232, 218])
const SAGE_PNG = makeSolidPng(240, 160, [58, 107, 88], [225, 240, 232])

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

test('v1.71 Deeper Insights image thumbnail fallback, full-screen lightbox preview, Prev/Next, zoom, in-place Add & corner select @visual', async ({ page }, info) => {
  await fresh(page)

  const deepPayload = {
    summary: 'Custom bespoke denim tailoring in Sion East, Mumbai.',
    kind: 'place',
    facts: [{ label: 'Specialty', value: 'Custom raw denim tailoring' }],
    links: [],
    suggestions: [],
    related: [],
    tags: ['Tailors'],
    dates: [],
    todos: [],
    follow_ups: ['Best selvedge denim mills in India'],
    image_queries: ['Arvind denim tailoring'],
  }

  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') {
      await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } })
      return
    }
    await route.fulfill({
      json: {
        candidates: [{
          content: { parts: [{ text: '```json\n' + JSON.stringify(deepPayload) + '\n```' }] },
        }],
      },
    })
  })

  await page.route('https://api.openverse.org/**', async (route) => {
    const url = route.request().url()
    // Simulate a broken thumbnail URL for img-0 -> WebImageThumb must automatically fall back to full imageUrl!
    if (url.includes('/broken-thumb-0')) {
      await route.fulfill({ status: 404, body: 'Not Found' })
      return
    }
    if (url.includes('/full-0')) {
      await route.fulfill({ status: 200, contentType: 'image/png', body: TERRACOTTA_PNG, headers: { 'access-control-allow-origin': '*' } })
      return
    }
    if (url.includes('/img-1')) {
      await route.fulfill({ status: 200, contentType: 'image/png', body: SAGE_PNG, headers: { 'access-control-allow-origin': '*' } })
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
            id: 'arvind-0',
            title: 'Arvind (company)',
            url: 'https://api.openverse.org/v1/images/full-0',
            thumbnail: 'https://api.openverse.org/v1/images/broken-thumb-0',
            foreign_landing_url: 'https://en.wikipedia.org/wiki/Arvind_(company)',
            source: 'Wikipedia',
            width: 960,
            height: 640,
          },
          {
            id: 'fashion-1',
            title: 'Fashion design',
            url: 'https://api.openverse.org/v1/images/img-1',
            thumbnail: 'https://api.openverse.org/v1/images/img-1',
            foreign_landing_url: 'https://en.wikipedia.org/wiki/Fashion_design',
            source: 'Wikipedia',
            width: 960,
            height: 640,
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

  await addAiKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Basu Tailors Sion', 'Custom jeans tailoring in Mumbai.')
  await card(page, 'Basu Tailors Sion').click()
  await page.locator('[data-testid="note-insights"] > summary').click()

  await page.getByTestId('deep-include-images').check()
  await page.getByTestId('deep-insights-run').click()
  await expect(page.getByTestId('deep-images-section')).toBeVisible()

  // Verify thumbnail 0 automatically fell back from broken thumbnailUrl -> full imageUrl and uses no-referrer!
  const thumb0Img = page.getByTestId('deep-image-thumb-0').locator('img')
  await expect(thumb0Img).toHaveAttribute('referrerpolicy', 'no-referrer')
  await expect(thumb0Img).toHaveAttribute('src', 'https://api.openverse.org/v1/images/full-0')
  await expect.poll(async () => thumb0Img.evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth > 0)).toBe(true)

  // Corner select still supports multi-select without opening lightbox
  await page.getByTestId('deep-image-select-0').click()
  await page.getByTestId('deep-image-select-1').click()
  await expect(page.getByTestId('deep-images-add-selected')).toContainText('Add 2 to note')
  await expect(page.getByTestId('web-image-lightbox')).toHaveCount(0)

  // Tapping thumbnail opens full-screen preview lightbox!
  await page.getByTestId('deep-image-thumb-0').click()
  await expect(page.getByTestId('web-image-lightbox')).toBeVisible()
  await expect(page.getByTestId('web-image-preview-title')).toHaveText('Arvind (company)')
  await expect(page.getByTestId('web-image-preview-counter')).toContainText('1 / 2')
  await expect(page.getByTestId('web-image-preview-source')).toHaveAttribute('href', 'https://en.wikipedia.org/wiki/Arvind_(company)')
  await expect(page.getByTestId('web-image-preview-prev')).toBeDisabled()
  await expect(page.getByTestId('web-image-preview-next')).toBeEnabled()

  const lbImg = page.getByTestId('web-image-preview-stage').locator('img')
  await expect.poll(async () => lbImg.evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth > 0)).toBe(true)

  await settle(page)
  await checkLayout(page, 'v171-deep-lightbox')
  await shot(page, info, 'v171-deep-lightbox')

  // Tap stage toggles 2x zoom cleanly
  await expect(page.getByTestId('web-image-preview-stage')).toHaveAttribute('data-zoomed', 'false')
  await page.getByTestId('web-image-preview-stage').click()
  await expect(page.getByTestId('web-image-preview-stage')).toHaveAttribute('data-zoomed', 'true')
  await page.getByTestId('web-image-preview-stage').click()
  await expect(page.getByTestId('web-image-preview-stage')).toHaveAttribute('data-zoomed', 'false')

  // Click "Add to note" inside lightbox -> stays open, switches in place to "Added" and attaches image to note!
  await page.getByTestId('web-image-preview-add').click()
  await expect(page.getByTestId('web-image-preview-add')).toContainText('Added')
  await expect(page.getByTestId('web-image-preview-add')).toBeDisabled()
  await expect(page.getByTestId('web-image-lightbox')).toBeVisible()

  // ArrowRight navigates to image 2 / 2 -> Add button re-enables for the next image!
  await page.keyboard.press('ArrowRight')
  await expect(page.getByTestId('web-image-preview-title')).toHaveText('Fashion design')
  await expect(page.getByTestId('web-image-preview-counter')).toContainText('2 / 2')
  await expect(page.getByTestId('web-image-preview-prev')).toBeEnabled()
  await expect(page.getByTestId('web-image-preview-next')).toBeDisabled()
  await expect(page.getByTestId('web-image-preview-add')).toBeEnabled()
  await expect(page.getByTestId('web-image-preview-add')).toContainText('Add to note')

  // Escape closes ONLY the lightbox (note editor stays open!) and tile 0 shows Added, remaining selected = 1
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('web-image-lightbox')).toHaveCount(0)
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('deep-image-tile-0')).toContainText('Added')
  await expect(page.getByTestId('deep-images-add-selected')).toContainText('Add 1 to note')
  await expect(page.locator('.attachments img')).toHaveCount(1)
})

test('v1.71 Web image preview shows clean unavailable state when all URLs fail', async ({ page }) => {
  await fresh(page)

  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } })
      return
    }
    await route.fulfill({
      json: {
        candidates: [{
          content: {
            parts: [{
              text: JSON.stringify({
                summary: 'Test summary',
                kind: 'topic',
                facts: [],
                links: [],
                suggestions: [],
                related: [],
                tags: [],
                dates: [],
                todos: [],
                follow_ups: [],
                image_queries: ['Broken demo'],
              }),
            }],
          },
        }],
      },
    })
  })
  await page.route('https://api.openverse.org/**', async (route) => {
    const url = route.request().url()
    if (url.includes('/dead-')) {
      await route.fulfill({ status: 404, body: 'gone' })
      return
    }
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      headers: { 'access-control-allow-origin': '*' },
      body: JSON.stringify({
        page_count: 1,
        results: [{
          id: 'dead-1',
          title: 'Dead image link',
          url: 'https://api.openverse.org/v1/images/dead-full',
          thumbnail: 'https://api.openverse.org/v1/images/dead-thumb',
          foreign_landing_url: 'https://example.com',
          source: 'Example',
        }],
      }),
    })
  })
  await page.route('https://commons.wikimedia.org/**', async (route) => {
    await route.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*' }, body: JSON.stringify({ query: { pages: {} } }) })
  })
  await page.route('https://en.wikipedia.org/**', async (route) => {
    await route.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*' }, body: JSON.stringify({ query: { pages: {} } }) })
  })

  await addAiKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Broken Image Test', 'Testing unavailable preview fallback.')
  await card(page, 'Broken Image Test').click()
  await page.locator('[data-testid="note-insights"] > summary').click()
  await page.getByTestId('deep-include-images').check()
  await page.getByTestId('deep-insights-run').click()

  await expect(page.getByTestId('deep-image-tile-0').getByTestId('web-image-unavailable')).toBeVisible()
  await expect(page.getByTestId('deep-image-tile-0')).toContainText('Preview unavailable')
})

test('v1.71 Search web images corner zoom opens lightbox, toggles Select/Selected, Escape keeps Search modal open', async ({ page }) => {
  await fresh(page)

  await page.route('https://api.openverse.org/**', async (route) => {
    const url = route.request().url()
    if (url.includes('/img/')) {
      await route.fulfill({ status: 200, contentType: 'image/png', body: SAGE_PNG, headers: { 'access-control-allow-origin': '*' } })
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
            id: 'goa-1',
            title: 'Baga Beach Goa',
            url: 'https://api.openverse.org/v1/images/img/goa-1',
            thumbnail: 'https://api.openverse.org/v1/images/img/goa-1',
            foreign_landing_url: 'https://flickr.com/photos/goa-1',
            source: 'flickr',
          },
          {
            id: 'goa-2',
            title: 'Chapora Fort Sunset',
            url: 'https://api.openverse.org/v1/images/img/goa-2',
            thumbnail: 'https://api.openverse.org/v1/images/img/goa-2',
            foreign_landing_url: 'https://flickr.com/photos/goa-2',
            source: 'flickr',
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

  await page.goto('./#/notes')
  await page.getByTestId('fab').click()
  await page.getByTestId('fab-web-images').click()
  await expect(page.getByTestId('web-image-dialog')).toBeVisible()

  await page.getByTestId('web-image-query').fill('Goa')
  await page.getByTestId('web-image-search-btn').click()
  await expect(page.getByTestId('web-image-preview-btn-0')).toBeVisible()

  // Corner preview button opens lightbox cleanly over WebImageDialog
  await page.getByTestId('web-image-preview-btn-0').click()
  await expect(page.getByTestId('web-image-lightbox')).toBeVisible()
  await expect(page.getByTestId('web-image-preview-title')).toHaveText('Baga Beach Goa')
  await expect(page.getByTestId('web-image-preview-add')).toContainText('Select')

  // Toggle Select -> Selected in place
  await page.getByTestId('web-image-preview-add').click()
  await expect(page.getByTestId('web-image-preview-add')).toContainText('Selected')

  // Escape closes ONLY the lightbox; WebImageDialog stays open with 1 selected!
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('web-image-lightbox')).toHaveCount(0)
  await expect(page.getByTestId('web-image-dialog')).toBeVisible()
  await expect(page.getByTestId('web-image-tile-0')).toHaveAttribute('aria-pressed', 'true')
  await expect(page.getByTestId('web-image-submit')).toContainText('New note (1)')
})
