import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

const TINY_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
)

/** Minimal valid silent WAV header+payload (44 bytes + 16 samples) so <audio> loads cleanly in headless Chromium. */
function makeTinyWavBase64(): string {
  const buf = Buffer.alloc(60)
  buf.write('RIFF', 0)
  buf.writeUInt32LE(52, 4)
  buf.write('WAVE', 8)
  buf.write('fmt ', 12)
  buf.writeUInt32LE(16, 16)
  buf.writeUInt16LE(1, 20) // PCM
  buf.writeUInt16LE(1, 22) // mono
  buf.writeUInt32LE(8000, 24) // 8kHz
  buf.writeUInt32LE(8000, 28) // byte rate
  buf.writeUInt16LE(1, 32) // block align
  buf.writeUInt16LE(8, 34) // bits per sample
  buf.write('data', 36)
  buf.writeUInt32LE(16, 40)
  buf.fill(0x80, 44)
  return buf.toString('base64')
}

async function mockWebImageWithFakeFullUrl(page: Page) {
  await page.route('https://api.openverse.org/**', async (route) => {
    const url = route.request().url()
    if (url.includes('/fake-html/')) {
      await route.fulfill({
        status: 200,
        contentType: 'image/jpeg',
        headers: { 'access-control-allow-origin': '*' },
        body: '<!DOCTYPE html><html>Hotlink blocked</html>',
      })
      return
    }
    if (url.includes('/real-thumb/')) {
      await route.fulfill({
        status: 200,
        contentType: 'application/octet-stream',
        headers: { 'access-control-allow-origin': '*' },
        body: TINY_PNG,
      })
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
            id: 'ov-fallback-1',
            title: 'Baga Sunset',
            url: 'https://api.openverse.org/fake-html/1',
            thumbnail: 'https://api.openverse.org/real-thumb/1',
            foreign_landing_url: 'https://flickr.com/photos/1',
            source: 'flickr',
            width: 800,
            height: 600,
          },
        ],
      }),
    })
  })
  await page.route('https://commons.wikimedia.org/**', (r) => r.fulfill({ status: 200, contentType: 'application/json', body: '{"query":{}}' }))
  await page.route('https://en.wikipedia.org/**', (r) => r.fulfill({ status: 200, contentType: 'application/json', body: '{"query":{}}' }))
}

test('v1.69.1 Bug 1: Web image search rejects spoofed HTML full URL, falls back to thumbnail, and opens existing note at top @visual', async ({ page }, info) => {
  await fresh(page)
  await mockWebImageWithFakeFullUrl(page)

  // Seed a long note so scrollTop clearly distinguishes top (where images render) vs bottom!
  const longBody = Array.from({ length: 30 }, (_, i) => `Paragraph ${i + 1}: Travel itinerary details and hotel confirmations.`).join('\n\n')
  await newTextNote(page, 'Long Goa Itinerary', longBody)

  // Pin existing note on bottom capture bar.
  await page.getByTestId('capture-pick-existing').click()
  await page.getByTestId('existing-note-list').getByRole('option', { name: /Long Goa Itinerary/ }).click()
  await expect(page.getByTestId('capture-target-pill')).toContainText('Adding to: Long Goa Itinerary')

  // Open Web Image Search from capture bar / FAB menu (works on all widths including 320px).
  const directBtn = page.getByTestId('new-web-images')
  if (await directBtn.isVisible()) {
    await directBtn.click()
  } else {
    await page.getByTestId('fab').click()
    await page.getByTestId('fab-web-images').click()
  }
  await expect(page.getByTestId('web-image-dialog')).toBeVisible()
  await page.getByTestId('web-image-query').fill('Goa')
  await page.getByTestId('web-image-search-btn').click()
  await expect(page.getByTestId('web-image-tile-0')).toBeVisible()
  await page.getByTestId('web-image-tile-0').click()
  await page.getByTestId('web-image-submit').click()

  // Note opens with the fallback PNG attached AND stays scrolled near the top so the image is immediately visible!
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('attachment-image')).toHaveCount(1)
  await expect(page.getByTestId('attachment-image').locator('img')).toBeVisible()
  await settle(page)
  const scrollTop = await page.locator('[data-testid="note-editor"] .editor-scroll').evaluate((el) => el.scrollTop)
  expect(scrollTop).toBeLessThan(80)
  await checkLayout(page, 'v1691_web_image_appended_top')
  await shot(page, info, 'v1691_web_image_appended_top')
})

test('v1.69.1 Bug 2: Drive-synced voice blob without MIME type is re-wrapped and playable in VoiceRow @visual', async ({ page }, info) => {
  await fresh(page)
  const wavB64 = makeTinyWavBase64()

  // Seed a note with a VOICE attachment whose blob in IndexedDB has application/octet-stream (like Drive sync).
  await page.evaluate(async (b64) => {
    const raw = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))
    const octetBlob = new Blob([raw], { type: 'application/octet-stream' })
    const req = indexedDB.open('mykeep')
    const idb = await new Promise<IDBDatabase>((res, rej) => {
      req.onsuccess = () => res(req.result)
      req.onerror = () => rej(req.error)
    })
    const now = Date.now()
    const note = {
      id: 'voice-test-note',
      title: 'Voice Memo Test',
      body: 'Recorded clip attached below.',
      noteType: 'TEXT',
      colorKey: 'DEFAULT',
      isPinned: false,
      isArchived: false,
      isTrashed: false,
      isLocked: false,
      tagIds: [],
      checklist: [],
      attachments: [
        {
          id: 'voice-att-1',
          type: 'VOICE',
          caption: 'Quick voice memo',
          mimeType: 'audio/wav',
          durationMs: 4000,
          createdAt: now,
          transcript: 'Remember to verify audio playback',
        },
      ],
      createdAt: now,
      updatedAt: now,
    }
    const tx = idb.transaction(['notes', 'blobs'], 'readwrite')
    tx.objectStore('notes').put(note)
    tx.objectStore('blobs').put(octetBlob, 'voice-att-1')
    await new Promise<void>((res, rej) => {
      tx.oncomplete = () => res()
      tx.onerror = () => rej(tx.error)
    })
    idb.close()
  }, wavB64)

  await page.reload()
  await card(page, 'Voice Memo Test').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  const voiceRow = page.getByTestId('attachment-voice')
  await expect(voiceRow).toBeVisible()
  const audioEl = voiceRow.locator('audio')
  await expect(audioEl).toBeVisible()
  const src = await audioEl.getAttribute('src')
  expect(src).toMatch(/^blob:/)

  // Verify the blob URL was re-wrapped with the audio/wav MIME type instead of application/octet-stream!
  const fetchedMime = await page.evaluate(async (u) => {
    const r = await fetch(u!)
    return (await r.blob()).type
  }, src)
  expect(fetchedMime).toBe('audio/wav')
  await checkLayout(page, 'v1691_voice_playback_row')
  await shot(page, info, 'v1691_voice_playback_row')
})

test('v1.69.1 Bug 3: Capture-bar Today daily note & journal append to pinned existing note while top bar still opens standalone daily note @visual', async ({ page }, info) => {
  await fresh(page)

  // Seed a target TEXT note AND yesterday's daily note with an unticked carry-over item.
  await newTextNote(page, 'Project Running Log', 'Initial project update.')
  await page.evaluate(async () => {
    const req = indexedDB.open('mykeep')
    const idb = await new Promise<IDBDatabase>((res, rej) => {
      req.onsuccess = () => res(req.result)
      req.onerror = () => rej(req.error)
    })
    const y = new Date(Date.now() - 86_400_000)
    const key = `daily:${y.getFullYear()}-${String(y.getMonth() + 1).padStart(2, '0')}-${String(y.getDate()).padStart(2, '0')}`
    const now = Date.now() - 86_400_000
    const prevDaily = {
      id: 'prev-daily-note',
      title: 'Daily · Yesterday',
      body: '',
      noteType: 'CHECKLIST',
      colorKey: 'DEFAULT',
      isPinned: false,
      isArchived: false,
      isTrashed: false,
      isLocked: false,
      sourceFingerprint: key,
      tagIds: [],
      checklist: [
        { id: 'ci-1', text: 'Call electrician', isChecked: false, sortOrder: 0, indentLevel: 0 },
        { id: 'ci-2', text: 'Finished task', isChecked: true, sortOrder: 1, indentLevel: 0 },
      ],
      attachments: [],
      createdAt: now,
      updatedAt: now,
    }
    const tx = idb.transaction(['notes'], 'readwrite')
    tx.objectStore('notes').put(prevDaily)
    await new Promise<void>((res, rej) => {
      tx.oncomplete = () => res()
      tx.onerror = () => rej(tx.error)
    })
    idb.close()
  })
  await page.reload()
  await expect(card(page, 'Project Running Log')).toBeVisible()

  // Pin "Project Running Log" on the bottom capture bar.
  await page.getByTestId('capture-pick-existing').click()
  await page.getByTestId('existing-note-list').getByRole('option', { name: /Project Running Log/ }).click()
  await expect(page.getByTestId('capture-target-pill')).toContainText('Adding to: Project Running Log')

  // Open FAB capture menu -> verify label changed to "Append today's daily note" & click it!
  await page.getByTestId('fab').click()
  await expect(page.getByTestId('fab-daily')).toHaveText("Append today's daily note")
  await expect(page.getByTestId('fab-journal')).toHaveText("Append today's journal")
  await page.getByTestId('fab-daily').click()

  // Existing note opens with today's dated heading + carried-over unticked item appended!
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-title')).toHaveText('Project Running Log')
  await expect(page.getByTestId('read-body')).toContainText('Initial project update.')
  await expect(page.getByTestId('read-body')).toContainText('Daily ·')
  await expect(page.getByTestId('read-body')).toContainText('Call electrician')
  await expect(page.getByTestId('read-body')).not.toContainText('Finished task')
  await checkLayout(page, 'v1691_daily_appended_to_existing')
  await shot(page, info, 'v1691_daily_appended_to_existing')

  // Back to Home -> Today's journal also appends to the still-pinned existing note!
  await page.getByTestId('editor-back').click()
  await expect(page.getByTestId('capture-target-pill')).toContainText('Adding to: Project Running Log')
  await page.getByTestId('fab').click()
  await page.getByTestId('fab-journal').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('read-title')).toHaveText('Project Running Log')
  await expect(page.getByTestId('read-body')).toContainText('Journal ·')

  // Top-bar "Today's note" button (on wide viewports) still opens the standalone daily note even while pinned!
  await page.getByTestId('editor-back').click()
  const topDaily = page.getByTestId('open-daily')
  if (await topDaily.isVisible()) {
    await topDaily.click()
    await expect(page.getByTestId('note-editor')).toBeVisible()
    await expect(page.getByTestId('editor-title')).toHaveValue(/^Daily ·/)
  }
})
