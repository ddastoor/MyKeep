import zlib from 'node:zlib'
import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

function makePng(rgb: [number, number, number]): Buffer {
  const w = 160, h = 110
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
  ihdr.writeUInt32BE(w, 0)
  ihdr.writeUInt32BE(h, 4)
  ihdr[8] = 8
  ihdr[9] = 2
  const raw = Buffer.alloc(h * (1 + w * 3))
  for (let y = 0; y < h; y++) {
    const s = y * (1 + w * 3)
    raw[s] = 0
    for (let x = 0; x < w; x++) {
      const off = s + 1 + x * 3
      raw[off] = rgb[0]; raw[off + 1] = rgb[1]; raw[off + 2] = rgb[2]
    }
  }
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))])
}

const PNG_A = makePng([184, 93, 59])
const PNG_B = makePng([58, 107, 88])
const PNG_C = makePng([74, 108, 148])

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

test('v1.72 Part A: Deeper Insights blocks note duplicates, "+ More insights" appends fresh text & paginated images, Refresh auto-retries @visual', async ({ page }, info) => {
  await fresh(page)

  let aiCalls = 0
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') {
      await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } })
      return
    }
    aiCalls++
    const replies: Record<number, unknown> = {
      // Pass 1: includes items ALREADY in the note (must be stripped!) + net-new Round 1 items
      1: {
        summary: 'Key tailoring details and fabric sources in Mumbai.',
        kind: 'place',
        facts: [
          { label: 'Location', value: 'Sion East, Mumbai' }, // already in note -> stripped!
          { label: 'Contact', value: '98201-12345' }, // already in note -> stripped!
          { label: 'Turnaround', value: 'Typically 7 to 10 days for bespoke denim' }, // net-new!
        ],
        links: [],
        suggestions: [{ text: 'Request sanforized selvedge weight samples', type: 'tip', value: null, at: null, id: null }],
        related: [],
        tags: ['Tailors'],
        dates: [],
        todos: ['Call Basu before Friday', 'Bring your best-fitting jeans for measurements'], // first already in note -> stripped!
        follow_ups: ['Compare Japanese vs Indian selvedge mills'],
        image_queries: ['Arvind denim fabric'],
      },
      // Pass 2 ("+ More insights"): brand-new angle + new image query
      2: {
        summary: 'Care, wash frequency, and chain-stitch hemming tips.',
        kind: 'place',
        facts: [{ label: 'Hemming', value: 'Ask for Union Special chain-stitch hem for vintage roping' }],
        links: [],
        suggestions: [{ text: 'Cold-soak raw denim before first wear', type: 'tip', value: null, at: null, id: null }],
        related: [],
        tags: [],
        dates: [],
        todos: [],
        follow_ups: ['Best denim repair shops in Mumbai'],
        image_queries: ['Chain stitch denim hem'],
      },
      // Pass 3 ("Refresh" attempt 1): repeats Round 1 -> triggers 1-shot silent retry!
      3: {
        summary: 'Repeated pass.',
        kind: 'place',
        facts: [{ label: 'Turnaround time', value: 'Typically 7 to 10 days for bespoke denim' }],
        links: [],
        suggestions: [],
        related: [],
        tags: [],
        dates: [],
        todos: [],
        follow_ups: [],
        image_queries: ['Arvind denim fabric'],
      },
      // Pass 3 ("Refresh" automatic retry): brand-new angle!
      4: {
        summary: 'Alternative tailors and fabric weight pricing breakdown.',
        kind: 'place',
        facts: [{ label: 'Selvedge weight', value: '12-14 oz ideal for Mumbai humidity' }],
        links: [],
        suggestions: [],
        related: [],
        tags: [],
        dates: [],
        todos: [],
        follow_ups: [],
        image_queries: ['Selvedge denim texture'],
      },
    }
    const payload = replies[aiCalls] ?? replies[4]
    await route.fulfill({
      json: { candidates: [{ content: { parts: [{ text: '```json\n' + JSON.stringify(payload) + '\n```' }] } }] },
    })
  })

  await page.route('https://api.openverse.org/**', async (route) => {
    const url = route.request().url()
    if (url.includes('/img/a')) { await route.fulfill({ status: 200, contentType: 'image/png', body: PNG_A, headers: { 'access-control-allow-origin': '*' } }); return }
    if (url.includes('/img/b')) { await route.fulfill({ status: 200, contentType: 'image/png', body: PNG_B, headers: { 'access-control-allow-origin': '*' } }); return }
    if (url.includes('/img/c')) { await route.fulfill({ status: 200, contentType: 'image/png', body: PNG_C, headers: { 'access-control-allow-origin': '*' } }); return }
    const q = new URL(url).searchParams.get('q') ?? ''
    const results = q.toLowerCase().includes('chain')
      ? [{ id: 'ov-b', title: 'Chain Stitch Hem Detail', url: 'https://api.openverse.org/img/b', thumbnail: 'https://api.openverse.org/img/b', foreign_landing_url: 'https://example.com/b', source: 'Openverse' }]
      : q.toLowerCase().includes('texture')
        ? [{ id: 'ov-c', title: 'Raw Selvedge Fabric Weave', url: 'https://api.openverse.org/img/c', thumbnail: 'https://api.openverse.org/img/c', foreign_landing_url: 'https://example.com/c', source: 'Openverse' }]
        : [{ id: 'ov-a', title: 'Arvind Denim Mill Roll', url: 'https://api.openverse.org/img/a', thumbnail: 'https://api.openverse.org/img/a', foreign_landing_url: 'https://example.com/a', source: 'Openverse' }]
    await route.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*' }, body: JSON.stringify({ page_count: 2, results }) })
  })
  await page.route('https://commons.wikimedia.org/**', async (route) => {
    await route.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*' }, body: JSON.stringify({ query: { pages: {} } }) })
  })
  await page.route('https://en.wikipedia.org/**', async (route) => {
    await route.fulfill({ status: 200, contentType: 'application/json', headers: { 'access-control-allow-origin': '*' }, body: JSON.stringify({ query: { pages: {} } }) })
  })

  await addAiKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Basu Tailors', 'Shop 1, Sion East, Mumbai.\nPhone: +91 98201-12345\n- Call Basu before Friday')
  await card(page, 'Basu Tailors').click()
  await page.locator('[data-testid="note-insights"] > summary').click()

  await page.getByTestId('deep-include-images').check()
  await page.getByTestId('deep-insights-run').click()

  // Pass 1: already-in-note facts & bullet todo are STRIPPED, only net-new items + image A appear!
  await expect(page.getByTestId('deep-facts')).toContainText('7 to 10 days for bespoke denim')
  await expect(page.getByTestId('deep-facts')).not.toContainText('Sion East, Mumbai')
  await expect(page.getByTestId('deep-facts')).not.toContainText('98201-12345')
  await expect(page.getByTestId('deep-todos')).toContainText('Bring your best-fitting jeans')
  await expect(page.getByTestId('deep-todos')).not.toContainText('Call Basu before Friday')
  await expect(page.getByTestId('deep-image-tile-0')).toContainText('Arvind Denim Mill Roll')

  // Click "+ More insights" -> APPENDS Round 2 without wiping Round 1, with brand-new text & image B!
  await page.getByTestId('deep-more-insights').click()
  await expect(page.getByTestId('deep-round-label-1')).toContainText('More insights · Round 2')
  await expect(page.getByTestId('deep-turn-0')).toBeVisible()
  await expect(page.getByTestId('deep-turn-facts-1')).toContainText('Union Special chain-stitch hem')
  await expect(page.getByTestId('deep-turn-image-tile-1-0')).toContainText('Chain Stitch Hem Detail')

  await page.getByTestId('deep-round-label-1').scrollIntoViewIfNeeded()
  await settle(page)
  await checkLayout(page, 'v172-deep-more-insights')
  await shot(page, info, 'v172-deep-more-insights')

  // Click Refresh -> attempt 1 repeats Round 1, 1-shot silent retry recovers brand-new text & image C!
  await page.getByTestId('deep-insights-refresh').click()
  await expect(page.getByTestId('deep-facts')).toContainText('12-14 oz ideal for Mumbai humidity')
  await expect(page.getByTestId('deep-image-tile-0')).toContainText('Raw Selvedge Fabric Weave')
  expect(aiCalls).toBe(4)
})

test('v1.72 Part B: Lossless Restructure Note catches dropped details, restores in 1 tap, compares before/after & saves cleanly @visual', async ({ page }, info) => {
  await fresh(page)

  let callNum = 0
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } })
      return
    }
    callNum++
    const text = callNum === 1
      ? '## Advisor\nNitesh Patidar — email nitesh@example.com.' // dropped ARN-364941, ₹5,000, phone, URL, [[Tax 2027]]
      : '## Advisor Details\n- **Name:** Nitesh Patidar\n- **Email:** nitesh@example.com\n- **Phone:** +91 98201-12345\n- **AMFI Reg:** ARN-364941\n- **Fee:** ₹5,000\n- **Website:** https://patidar.example.com\n- **Related:** [[Tax 2027]]'
    await route.fulfill({
      json: { candidates: [{ content: { parts: [{ text: JSON.stringify({ text }) }] } }] },
    })
  })

  await addAiKey(page)
  await page.goto('./#/notes')
  await newTextNote(
    page,
    'Nitesh Patidar',
    'nitesh@example.com +91 98201-12345 ARN-364941 fee ₹5,000 https://patidar.example.com [[Tax 2027]]',
  )
  await card(page, 'Nitesh Patidar').click()

  // Open ✨ AI menu -> featured Restructure note banner -> Auto (best fit)
  await page.getByTestId('editor-ai').click()
  await expect(page.getByTestId('ai-dialog-restructure')).toBeVisible()
  await page.getByTestId('ai-dialog-restructure').click()
  await expect(page.getByTestId('ai-restructure-panel')).toBeVisible()
  await page.getByTestId('ai-restructure-auto').click()

  // Preservation audit flags the dropped details!
  await expect(page.getByTestId('ai-restructure-audit-warn')).toBeVisible()
  await expect(page.getByTestId('ai-restructure-audit-warn')).toContainText('ARN-364941')
  await expect(page.getByTestId('ai-restructure-audit-warn')).toContainText('5,000')
  await expect(page.getByTestId('ai-restructure-audit-warn')).toContainText('[[Tax 2027]]')

  // 1-tap Restore missing details -> green Verified badge!
  await page.getByTestId('ai-restructure-fix').click()
  await expect(page.getByTestId('ai-restructure-audit-ok')).toBeVisible()

  // Toggle Compare before / after view and verify clean layout
  await page.getByTestId('ai-restructure-compare-tab').click()
  await expect(page.getByTestId('ai-restructure-compare-view')).toBeVisible()
  await settle(page)
  await checkLayout(page, 'v172-restructure-compare')
  await shot(page, info, 'v172-restructure-compare')

  // Replace note -> lossless structured markdown saved!
  await page.getByTestId('ai-apply-replace').click()
  await expect(page.getByTestId('ai-note-dialog')).toHaveCount(0)
  await expect(page.getByTestId('read-body')).toContainText('ARN-364941')
  await expect(page.getByTestId('read-body')).toContainText('₹5,000')
  await expect(page.getByTestId('read-body')).toContainText('Tax 2027')
})

test('v1.72 Part C: Pick Notes multi-keyword search preserves picks across searches with Select all & persistent chips tray @visual', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Basu Tailors', 'Sion East bespoke jeans')
  await newTextNote(page, 'Dagli Tailors', 'Custom shirts and suits')
  await newTextNote(page, 'Office chairs', 'Mahim West ergonomic lumbar chair')
  await newTextNote(page, 'Dentist Appointment', 'Thursday at 4pm')

  await page.goto('./#/duplicates')
  await page.getByTestId('pick-merge-tab').click()
  await expect(page.getByTestId('pick-merge-row')).toHaveCount(4)

  // Search #1: "tailor" -> 2 matches -> 1-tap Select all (2)
  await page.getByTestId('pick-merge-search').fill('tailor')
  await expect(page.getByTestId('pick-merge-row')).toHaveCount(2)
  await page.getByTestId('pick-merge-select-matches').click()
  await expect(page.getByTestId('pick-merge-select-matches')).toContainText('Deselect matches (2)')
  await expect(page.getByTestId('pick-merge-selected-tray')).toContainText('Basu Tailors')
  await expect(page.getByTestId('pick-merge-selected-tray')).toContainText('Dagli Tailors')

  // Clear search & Search #2: "ergonomic" -> earlier 2 picks STAY selected in chips tray!
  await page.getByTestId('pick-merge-search-clear').click()
  await page.getByTestId('pick-merge-search').fill('ergonomic')
  await expect(page.getByTestId('pick-merge-row')).toHaveCount(1)
  await page.getByTestId('pick-merge-row').first().click()
  await expect(page.getByTestId('pick-merge-filter-selected')).toContainText('Selected (3)')
  await expect(page.getByTestId('pick-merge-button')).toContainText('Merge 3…')

  await settle(page)
  await checkLayout(page, 'v172-pick-notes-multi-search')
  await shot(page, info, 'v172-pick-notes-multi-search')

  // Remove 1 chip from tray ("Dagli Tailors") -> count updates to 2; Selected (2) filter shows exact 2 picks
  await page.getByTestId('pick-merge-selected-tray').getByRole('button', { name: /Remove Dagli Tailors/ }).click()
  await expect(page.getByTestId('pick-merge-button')).toContainText('Merge 2…')
  await page.getByTestId('pick-merge-search-clear').click()
  await page.getByTestId('pick-merge-filter-selected').click()
  await expect(page.getByTestId('pick-merge-row')).toHaveCount(2)

  // Merge -> opens combined note containing both Basu Tailors & Office chairs!
  await page.getByTestId('pick-merge-button').click()
  await page.getByTestId('merge-confirm').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-body')).toContainText('Sion East bespoke jeans')
  await expect(page.getByTestId('read-body')).toContainText('Mahim West ergonomic lumbar chair')
})
