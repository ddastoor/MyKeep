import { expect, test } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

test('v1.72.1: Insights shows AI-key setup prompt without a key and syncs live across tabs via storage events @visual', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Asian Store', 'Check weekend hours')
  await card(page, 'Asian Store').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-ai')).toHaveCount(0)

  // Open Insights: Deeper insights run section stays hidden, subtle setup prompt is shown.
  await page.locator('[data-testid="note-insights"] > summary').click()
  await expect(page.getByTestId('deep-insights')).toHaveCount(0)
  await expect(page.getByTestId('deep-insights-setup')).toBeVisible()
  await expect(page.getByTestId('deep-insights-setup-btn')).toBeVisible()
  await settle(page)
  await checkLayout(page, 'v1721-insights-no-key')
  await shot(page, info, 'v1721-insights-no-key')

  // Simulate another browser tab saving an AI key -> updates this tab immediately without reload!
  await page.evaluate(() => {
    localStorage.setItem('mykeep-ai-key-v1', JSON.stringify({
      provider: 'gemini',
      model: 'gemini-flash-latest',
      salt: 'AAAA',
      iv: 'AAAA',
      data: 'AAAA',
      kdf: 'argon2id',
      iterations: 3,
      memoryKiB: 65536,
      parallelism: 1,
      savedAt: Date.now(),
    }))
    window.dispatchEvent(new StorageEvent('storage', { key: 'mykeep-ai-key-v1' }))
  })
  await expect(page.getByTestId('editor-ai')).toBeVisible()
  await expect(page.getByTestId('deep-insights-run')).toBeVisible()
  await expect(page.getByTestId('deep-insights-setup')).toHaveCount(0)

  // Simulate another tab deleting the key -> falls back cleanly to the setup prompt, which opens #/ai.
  await page.evaluate(() => {
    localStorage.removeItem('mykeep-ai-key-v1')
    window.dispatchEvent(new StorageEvent('storage', { key: 'mykeep-ai-key-v1' }))
  })
  await expect(page.getByTestId('deep-insights-setup-btn')).toBeVisible()
  await page.getByTestId('deep-insights-setup-btn').click()
  await expect(page).toHaveURL(/#\/ai$/)
  await expect(page.getByTestId('ai-setup')).toBeVisible()
})

test('v1.72.1: Suggested merges checkboxes select a subset (3 of 4 notes) and merge only ticked notes @visual', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Car Insurance 2024', 'Alpha policy details 2024')
  await newTextNote(page, 'Car Insurance 2025', 'Beta policy details 2025')
  await newTextNote(page, 'Car Insurance 2026', 'Gamma policy details 2026')
  await newTextNote(page, 'Health Insurance Other', 'Delta unrelated health plan')

  await page.goto('./#/duplicates')
  await page.getByTestId('merge-suggestions-tab').click()
  const group = page.getByTestId('merge-suggestion').first()
  await expect(group).toBeVisible()
  const mergeBtn = group.getByTestId('merge-suggestion-button')
  await expect(mergeBtn).toContainText('Merge 4 notes')

  // Untick 1 of the 4 notes -> count updates to "3 of 4 selected" and button to "Merge 3 notes…"
  const cards = group.getByTestId('note-card')
  await expect(cards).toHaveCount(4)
  const excludedCard = cards.filter({ hasText: 'Health Insurance Other' })
  await excludedCard.locator('.select-box').click()
  await expect(group).toContainText('3 of 4 selected')
  await expect(mergeBtn).toContainText('Merge 3 notes')
  await expect(excludedCard).not.toHaveClass(/selected/)

  await settle(page)
  await checkLayout(page, 'v1721-suggested-merges-3-of-4')
  await shot(page, info, 'v1721-suggested-merges-3-of-4')

  // Unticking down to 1 disables merge ("Pick 2 or more"); re-ticking back to 3 re-enables it!
  const card2024 = cards.filter({ hasText: 'Car Insurance 2024' })
  const card2025 = cards.filter({ hasText: 'Car Insurance 2025' })
  await card2024.locator('.select-box').click()
  await card2025.locator('.select-box').click()
  await expect(mergeBtn).toBeDisabled()
  await expect(mergeBtn).toContainText('Pick 2 or more')
  await card2024.locator('.select-box').click()
  await card2025.locator('.select-box').click()
  await expect(mergeBtn).toBeEnabled()
  await expect(mergeBtn).toContainText('Merge 3 notes')

  // Confirm merge of strictly the 3 ticked notes
  await mergeBtn.click()
  await expect(page.getByTestId('merge-dialog')).toContainText('Merge 3 notes')
  await page.getByTestId('merge-title').fill('Baleno Car Insurance Combined')
  await page.getByTestId('merge-confirm').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('note-editor')).toContainText('Alpha policy details 2024')
  await expect(page.getByTestId('note-editor')).toContainText('Beta policy details 2025')
  await expect(page.getByTestId('note-editor')).toContainText('Gamma policy details 2026')
  await expect(page.getByTestId('note-editor')).not.toContainText('Delta unrelated health plan')

  // Go back to Notes: only the merged note + the excluded 4th note remain active; the 3 merged originals moved to Trash!
  await page.getByTestId('editor-back').click()
  await page.goto('./#/notes')
  await expect(page.getByTestId('note-card')).toHaveCount(2)
  await expect(card(page, 'Baleno Car Insurance Combined')).toBeVisible()
  await expect(card(page, 'Health Insurance Other')).toBeVisible()
  await page.goto('./#/trash')
  await expect(page.getByTestId('note-card')).toHaveCount(3)
})
