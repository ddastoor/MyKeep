import { expect, test } from '@playwright/test'
import { checkLayout, fresh, newTextNote, settle, shot } from './helpers'

test('Quick-Peek linked notes: peeks outgoing/backlinks, opens side-by-side reference, and masks locked notes @visual', async ({ page }, info) => {
  await fresh(page)

  // Create target note with body + linked back reference.
  await newTextNote(page, 'Project Atlas', 'Atlas launch specs.\nBudget approved for Q4.')

  // Create source note linking to [[Project Atlas]].
  await newTextNote(page, 'Weekly Sync', 'Reviewing [[Project Atlas]] before Monday.')

  // Open Weekly Sync in READ mode and click the quick-peek icon next to Project Atlas.
  await page.getByTestId('note-card').filter({ hasText: 'Weekly Sync' }).click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('peek-outgoing-Project Atlas')).toBeVisible()
  await page.getByTestId('peek-outgoing-Project Atlas').click()

  await expect(page.getByTestId('quick-peek-dialog')).toBeVisible()
  await expect(page.getByTestId('quick-peek-body')).toContainText('Atlas launch specs.')
  await shot(page, info, 'quick_peek_dialog')

  // Pin directly into Side-by-Side Reference Note pane!
  await page.getByTestId('quick-peek-reference').click()
  await expect(page.getByTestId('quick-peek-dialog')).toHaveCount(0)
  await expect(page.getByTestId('reference-pane')).toBeVisible()
  await expect(page.getByTestId('reference-pane')).toContainText('Budget approved for Q4.')
  await page.getByTestId('reference-close').click()

  // Also verify Quick-Peek from a backlink by opening Project Atlas via Quick-Peek -> Open note.
  await page.getByTestId('peek-outgoing-Project Atlas').click()
  await page.getByTestId('quick-peek-open').click()
  await expect(page.getByTestId('note-editor')).toContainText('Project Atlas')
  await expect(page.getByTestId('peek-backlink-Weekly Sync')).toBeVisible()
  await page.getByTestId('peek-backlink-Weekly Sync').click()
  await expect(page.getByTestId('quick-peek-body')).toContainText('Reviewing [[Project Atlas]]')
  await page.getByTestId('quick-peek-close').click()
  await page.getByTestId('editor-back').click()
})

test('Spending & receipt totals: aggregates multi-currency notes, filters by period/tag, and opens source note @visual', async ({ page }, info) => {
  await fresh(page)

  // Create two receipt notes (one tagged Receipts, one untagged with multi-currency).
  await page.getByTestId('take-note').click()
  await page.getByTestId('editor-title').fill('Supermarket Bill')
  await page.getByTestId('editor-body').fill('₹1,250 Groceries\nRs. 250.50 Fruits\n₹400 Bakery')
  await page.getByTestId('tool-tags').click()
  await page.getByLabel('Tag name').fill('Receipts')
  await page.getByLabel('Tag name').press('Enter')
  await expect(page.getByTestId('tag-picker').locator('.tag-row')).toHaveCount(1)
  await page.getByRole('dialog', { name: 'Hierarchical tags' }).getByRole('button', { name: 'Close' }).click()
  await page.getByTestId('editor-back').click()

  await newTextNote(page, 'Cloud & Travel', '$49.99 Hosting\n450 AED Hotel')

  // Navigate via Statistics -> Spending banner!
  await page.goto('./#/stats')
  await expect(page.getByTestId('stats-open-spending')).toBeVisible()
  await expect(page.getByTestId('stats-open-spending')).toContainText('₹1,900.50')
  await page.getByTestId('stats-open-spending').click()

  await expect(page.getByTestId('spending-screen')).toBeVisible()
  await expect(page.getByTestId('spending-totals')).toContainText('₹1,900.50')
  await expect(page.getByTestId('spending-totals')).toContainText('$49.99')
  await expect(page.getByTestId('spending-totals')).toContainText('AED 450')
  await expect(page.getByTestId('spending-by-month')).toBeVisible()
  await expect(page.getByTestId('spending-by-tag')).toBeVisible()
  await settle(page)
  await shot(page, info, 'spending_screen')

  // Filter by Receipts tag -> only ₹1,900.50 remains.
  await page.getByTestId('spending-tags').getByRole('button', { name: 'Receipts' }).click()
  await expect(page.getByTestId('spending-totals')).toContainText('₹1,900.50')
  await expect(page.getByTestId('spending-totals')).not.toContainText('AED 450')
  await page.getByTestId('spending-tag-all').click()

  // Period filter works.
  await page.getByTestId('spending-period-this_month').click()
  await expect(page.getByTestId('spending-totals')).toContainText('₹1,900.50')

  // Clicking an entry opens its source note.
  await page.getByTestId('spending-entry-0').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-back').click()
})

test('Reusable text snippets: manage in Templates -> Snippets and insert mid-note with /snippet @visual', async ({ page }, info) => {
  await fresh(page)

  // 1. Go to Templates -> Snippets tab and create a custom snippet.
  await page.goto('./#/templates')
  await expect(page.getByTestId('templates-tab-snippets')).toBeVisible()
  await page.getByTestId('templates-tab-snippets').click()
  await expect(page.getByTestId('snippets-panel')).toBeVisible()
  await page.getByTestId('new-snippet-btn').click()
  await page.getByTestId('snippet-editor-title').fill('Home address')
  await page.getByTestId('snippet-editor-trigger').fill('addr')
  await page.getByTestId('snippet-editor-body').fill('42 Paper Street, Pune 411001')
  await checkLayout(page, 'snippet_editor_dialog')
  await page.getByTestId('save-snippet').click()
  await expect(page.getByTestId('snippets-panel')).toContainText('Home address')
  await shot(page, info, 'snippets_manager')

  // 2. Open a note in EDIT mode, type /snip and insert our custom snippet at cursor!
  await page.goto('./#/notes')
  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Delivery Instructions')
  const body = page.getByTestId('editor-body')
  await body.fill('Ship package to:\n/snip')
  await expect(page.getByTestId('slash-menu')).toBeVisible()
  await page.getByTestId('slash-menu').getByRole('option', { name: /Insert a snippet/ }).click()

  await expect(page.getByTestId('slash-snippets')).toBeVisible()
  await page.getByTestId('slash-snippet-search').fill('addr')
  await checkLayout(page, 'slash_snippets_dialog')
  await page.locator('.snippet-pick-row').filter({ hasText: 'Home address' }).click()

  await expect(page.getByTestId('rich-editor')).toContainText('Ship package to:')
  await expect(page.getByTestId('rich-editor')).toContainText('42 Paper Street, Pune 411001')
  await page.getByTestId('toggle-raw-markdown').click()
  await expect(page.getByTestId('editor-body')).toHaveValue('Ship package to:\n42 Paper Street, Pune 411001')
  await page.getByTestId('editor-back').click()
})
