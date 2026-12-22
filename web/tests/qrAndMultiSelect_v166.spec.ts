import { expect, test } from '@playwright/test'
import qrcode from 'qrcode-generator'
import { checkLayout, fresh, settle, shot } from './helpers'

/** Builds a realistic rectangular photo (720x520 PNG) with a UPI QR sticker sitting on a dark counter background. */
async function makeQrStickerPhotoPng(page: import('@playwright/test').Page, payload: string): Promise<Buffer> {
  const qr = qrcode(0, 'M')
  qr.addData(payload)
  qr.make()
  const count = qr.getModuleCount()
  const grid: boolean[][] = []
  for (let r = 0; r < count; r++) {
    const row: boolean[] = []
    for (let c = 0; c < count; c++) row.push(qr.isDark(r, c))
    grid.push(row)
  }

  const base64 = await page.evaluate(({ modules, n }) => {
    const w = 720
    const h = 520
    const canvas = document.createElement('canvas')
    canvas.width = w
    canvas.height = h
    const ctx = canvas.getContext('2d')!
    // Textured warm-brown counter background (like a real shop photo)
    ctx.fillStyle = '#3b2b22'
    ctx.fillRect(0, 0, w, h)
    ctx.fillStyle = '#6c4932'
    ctx.fillRect(0, 0, w, 90)
    ctx.fillStyle = '#1e3a8a'
    ctx.fillRect(140, 68, 340, 396)

    // White QR sticker with crisp quiet zone slightly off-center
    const stickerX = 165
    const stickerY = 95
    const stickerSize = 290
    ctx.fillStyle = '#ffffff'
    ctx.fillRect(stickerX, stickerY, stickerSize, stickerSize)

    const quiet = 3
    const cell = Math.floor(stickerSize / (n + quiet * 2))
    const offset = Math.floor((stickerSize - cell * n) / 2)
    ctx.fillStyle = '#000000'
    for (let r = 0; r < n; r++) {
      for (let c = 0; c < n; c++) {
        if (modules[r][c]) {
          ctx.fillRect(stickerX + offset + c * cell, stickerY + offset + r * cell, cell, cell)
        }
      }
    }
    return canvas.toDataURL('image/png').split(',')[1]
  }, { modules: grid, n: count })

  return Buffer.from(base64, 'base64')
}

test('QR photo auto-detection reconstructs a crisp square QR code and inserts it into the note @visual', async ({ page }, info) => {
  await fresh(page)

  const upiPayload = 'upi://pay?pa=pavwalla@paytm&pn=Pavwalla%20Shop&cu=INR'
  const photoBuf = await makeQrStickerPhotoPng(page, upiPayload)

  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Pavwalla gpay')

  // Attach a real photo containing a shopkeeper UPI QR sticker
  await page.getByTestId('file-input').setInputFiles({
    name: 'pavwalla-qr-photo.png',
    mimeType: 'image/png',
    buffer: photoBuf,
  })

  // Switch to READ mode (works in both READ and EDIT modes) — QR card detects automatically!
  await page.getByTestId('mode-read').click()
  const detectedCard = page.getByTestId('qr-detected-card')
  await expect(detectedCard).toBeVisible({ timeout: 10_000 })
  await expect(detectedCard).toContainText('UPI · Pavwalla Shop')
  await expect(detectedCard).toContainText('pavwalla@paytm')
  await shot(page, info, 'qr_detected_card')

  // Click "Insert clean QR" -> reconstructs 1024x1024 crisp square PNG and attaches it uncropped!
  await page.getByTestId('insert-clean-qr').click()
  await expect(page.getByText('Clean square QR added to note')).toBeVisible()
  const cleanImg = page.getByTestId('clean-qr-image')
  await expect(cleanImg).toBeVisible()

  // Verify the reconstructed QR renders as an uncropped square (aspect ratio ~1:1)
  const ratio = await cleanImg.evaluate((el) => {
    const r = el.getBoundingClientRect()
    return r.width / Math.max(1, r.height)
  })
  expect(ratio).toBeGreaterThan(0.95)
  expect(ratio).toBeLessThan(1.05)

  // Auto-banner hides once the matching clean QR is attached!
  await expect(detectedCard).toHaveCount(0)

  // Inside Insights, the QR reconstruction status confirms "Clean QR added"
  await page.getByTestId('note-insights').locator('summary').click()
  await expect(page.getByTestId('insights-qr-section')).toBeVisible()
  await expect(page.getByTestId('insights-qr-section')).toContainText('Clean QR added')
  await checkLayout(page, 'qr_inserted_and_insights')

  await page.getByTestId('editor-back').click()
})

test('Rich text editor supports cross-block multi-select delete, replacement, multi-block Bold, and Select All + Delete', async ({ page }) => {
  await fresh(page)

  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('rich-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Multi-select Rich Note')

  // Seed a rich multi-block document via Markdown toggle then return to Rich Text mode
  await page.getByTestId('toggle-raw-markdown').click()
  await page.getByTestId('editor-body').fill([
    '# Weekly Plan',
    '- **Buy** groceries',
    '- Call mom',
    '- [ ] File taxes',
    '> Stay focused',
    '---',
    '```ts',
    'const ready = true',
    '```',
  ].join('\n'))
  await page.getByTestId('toggle-raw-markdown').click()
  await expect(page.getByTestId('rich-block-0')).toContainText('Weekly Plan')

  // 1. Select across 3 blocks (from "Plan" in Heading 0 through Bullet 1 into "Call " in Bullet 2) and press Backspace!
  await page.evaluate(() => {
    const doc = document.querySelector('[data-testid="editor-body"]') as HTMLElement
    doc.focus()
    const b0 = doc.querySelector('[data-testid="rich-block-0"]')!
    const b2 = doc.querySelector('[data-testid="rich-block-2"]')!
    const firstText = (el: Element): Text => {
      const w = document.createTreeWalker(el, NodeFilter.SHOW_TEXT)
      return w.nextNode() as Text
    }
    const r = document.createRange()
    r.setStart(firstText(b0), 7) // after "Weekly "
    r.setEnd(firstText(b2), 5)   // after "Call " -> leaves "mom"
    const sel = window.getSelection()!
    sel.removeAllRanges()
    sel.addRange(r)
  })
  await page.keyboard.press('Backspace')

  await expect(page.getByTestId('rich-block-0')).toContainText('Weekly mom')
  await expect(page.getByTestId('rich-editor')).not.toContainText('Buy groceries')
  await expect(page.getByTestId('rich-editor')).toContainText('File taxes')
  await expect(page.getByTestId('rich-editor')).toContainText('Stay focused')

  // Verify underlying Markdown reflects exact cross-block deletion cleanly!
  await page.getByTestId('toggle-raw-markdown').click()
  const afterPartial = await page.getByTestId('editor-body').inputValue()
  expect(afterPartial).toContain('# Weekly mom\n- [ ] File taxes\n> Stay focused')
  await page.getByTestId('toggle-raw-markdown').click()

  // 2. Select across Task (block 1) and Quote (block 2) and apply Bold via toolbar!
  await page.evaluate(() => {
    const doc = document.querySelector('[data-testid="editor-body"]') as HTMLElement
    doc.focus()
    const b1 = doc.querySelector('[data-testid="rich-block-1"] .rich-line')!
    const b2 = doc.querySelector('[data-testid="rich-block-2"]')!
    const firstText = (el: Element): Text => {
      const w = document.createTreeWalker(el, NodeFilter.SHOW_TEXT)
      return w.nextNode() as Text
    }
    const r = document.createRange()
    r.setStart(firstText(b1), 0)
    const t2 = firstText(b2)
    r.setEnd(t2, t2.textContent!.length)
    const sel = window.getSelection()!
    sel.removeAllRanges()
    sel.addRange(r)
  })
  await page.getByTestId('format-bold').click()
  await expect(page.getByTestId('rich-block-1').locator('strong')).toContainText('File taxes')
  await expect(page.getByTestId('rich-block-2').locator('strong')).toContainText('Stay focused')

  // 3. Select All (ControlOrMeta+A) + Backspace clears the ENTIRE document (including divider and code block)!
  await page.getByTestId('rich-block-0').click()
  await page.keyboard.press('ControlOrMeta+a')
  await page.keyboard.press('Backspace')
  await expect(page.getByTestId('rich-editor')).not.toContainText('Weekly mom')
  await expect(page.getByTestId('rich-editor')).not.toContainText('const ready = true')

  await page.getByTestId('toggle-raw-markdown').click()
  await expect(page.getByTestId('editor-body')).toHaveValue('')
  await settle(page)
  await page.getByTestId('toggle-raw-markdown').click()
  await page.getByTestId('mode-read').click()
  await page.getByTestId('editor-back').click()
})
