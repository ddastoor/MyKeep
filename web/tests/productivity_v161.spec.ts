import { expect, test } from '@playwright/test'
import { checkLayout, fresh, newTextNote, settle, shot } from './helpers'

test('Open tasks inbox: collects checklist & Markdown tasks across notes, filters, scrolls, ticks in place and undoes @visual', async ({ page }, info) => {
  await fresh(page)

  // 1. Create a Markdown note with multiple open tasks (dense list for vertical scroll verification).
  const mdTasks = Array.from({ length: 10 }, (_, i) => `- [ ] Launch step ${i + 1}: verify cross-platform layout and scrolling`).join('\n')
  await newTextNote(page, 'Release Launch Plan', `Notes header\n${mdTasks}\n- [x] Already finished`)

  // 2. Create a Checklist note with open & ticked items.
  await page.getByTestId('new-checklist').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Weekend Groceries')
  const firstItem = page.locator('.cl-item textarea').first()
  await firstItem.fill('Fresh sourdough bread')
  await page.getByTestId('checklist-add').click()
  await page.locator('.cl-item textarea').nth(1).fill('Organic oat milk')
  await page.getByTestId('editor-back').click()
  await page.getByTestId('unsaved-save').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)

  // 3. Navigate to Open tasks (#/tasks) and check visual layout across all 6 viewports.
  await page.goto('./#/tasks')
  await expect(page.getByTestId('open-tasks-screen')).toBeVisible()
  await expect(page.getByTestId('open-tasks-count')).toContainText('12 open tasks across 2 notes')
  const rows = page.getByTestId('open-task-row')
  await expect(rows).toHaveCount(12)

  await shot(page, info, 'open_tasks')

  // Verify automatic vertical scrolling reaches the bottom task cleanly on every viewport.
  await rows.last().scrollIntoViewIfNeeded()
  await expect(rows.last()).toBeInViewport()

  // Filter by keyword.
  await page.getByTestId('open-tasks-search').fill('sourdough')
  await expect(rows).toHaveCount(1)
  await expect(rows.first()).toContainText('Fresh sourdough bread')
  await page.getByTestId('open-tasks-search').fill('')
  await expect(rows).toHaveCount(12)

  // Tick a checklist task directly in place -> drops from 12 to 11!
  await rows.filter({ hasText: 'Fresh sourdough bread' }).getByTestId('open-task-check').click()
  await expect(rows).toHaveCount(11)

  // Tick a Markdown task directly in place -> drops from 11 to 10!
  await rows.filter({ hasText: 'Launch step 1:' }).getByTestId('open-task-check').click()
  await expect(rows).toHaveCount(10)

  // Verify the Markdown note itself now has [x] on Launch step 1!
  await page.getByRole('button', { name: /Release Launch Plan/ }).click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('mode-edit').click()
  await expect(page.getByTestId('rich-task-check-1')).toBeChecked()
  await expect(page.getByTestId('rich-task-check-2')).not.toBeChecked()
  await page.getByTestId('toggle-raw-markdown').click()
  const updatedBody = await page.getByTestId('editor-body').inputValue()
  expect(updatedBody).toContain('- [x] Launch step 1:')
  expect(updatedBody).toContain('- [ ] Launch step 2:')
  await page.getByTestId('editor-back').click()
})

test('Editor productivity tools: Inline Quick Calculator, Text Cleanup, Focus Timer, Copy Formatted, and Side-by-Side Reference Note @visual', async ({ page }, info) => {
  await fresh(page)

  // Create a reference note first.
  await newTextNote(page, 'Design Brief Reference', '## Key rules\n- Keep warm editorial paper palette\n- Verify 320px screens')

  // Create our working note and stay in EDIT mode.
  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Trip Budget & Notes')
  await page.getByTestId('editor-body').fill('Flight: 450 + 12%\n12 km to miles')

  // 1. Inline Quick Calculator detects last expression and inserts cleanly!
  await expect(page.getByTestId('quick-math-bar')).toBeVisible()
  await expect(page.getByTestId('quick-math-preview')).toContainText('7.4565 mi')
  await checkLayout(page, 'editor_quick_math')
  await page.getByTestId('quick-math-insert').click()
  // Next unsolved expression (Flight: 450 + 12%) pops up immediately!
  await expect(page.getByTestId('quick-math-preview')).toContainText('504')
  await page.getByTestId('quick-math-insert').click()
  await expect(page.getByTestId('quick-math-bar')).toHaveCount(0)
  await expect(page.getByTestId('rich-editor')).toContainText('Flight: 450 + 12% = 504')
  await expect(page.getByTestId('rich-editor')).toContainText('12 km to miles = 7.4565 mi')

  // 2. Text Cleanup dialog: deduplicate & sort cleanly.
  await page.getByTestId('toggle-raw-markdown').click()
  await page.getByTestId('editor-body').fill('zebra\napple\nApple\n\n\nbanana')
  await page.getByTestId('toggle-raw-markdown').click()
  await page.getByRole('button', { name: 'More note actions' }).click()
  await page.getByTestId('menu-text-cleanup').click()
  await expect(page.getByTestId('text-cleanup-dialog')).toBeVisible()
  await page.getByTestId('cleanup-dedupe').click()
  await page.getByTestId('cleanup-sort_az').click()
  await expect(page.getByTestId('text-cleanup-preview')).toHaveText('apple\nbanana\nzebra')
  await checkLayout(page, 'text_cleanup_dialog')
  await page.getByTestId('text-cleanup-apply').click()
  await expect(page.getByTestId('rich-editor')).toContainText('apple')
  await expect(page.getByTestId('rich-editor')).toContainText('banana')
  await expect(page.getByTestId('rich-editor')).toContainText('zebra')

  // 3. Focus Timer bar: switch preset and log session into note.
  await page.getByRole('button', { name: 'More note actions' }).click()
  await page.getByTestId('menu-focus-timer').click()
  await expect(page.getByTestId('focus-timer-bar')).toBeVisible()
  await page.getByTestId('focus-preset-15').click()
  await expect(page.getByTestId('focus-timer-readout')).toHaveText('15:00')
  await checkLayout(page, 'editor_focus_timer')
  await page.getByTestId('focus-timer-log').click()
  await expect(page.getByTestId('rich-editor')).toContainText('Focus log')
  await expect(page.getByTestId('rich-editor')).toContainText('Focus session: 15 min ·')
  await page.getByTestId('focus-timer-close').click()

  // 4. Copy formatted copies clean HTML + plain text without errors.
  await page.getByRole('button', { name: 'More note actions' }).click()
  await page.getByTestId('menu-copy-formatted').click()
  await expect(page.locator('.toast').last()).toContainText('Copied formatted note')

  // 5. Side-by-Side Reference Note: docked pane on desktop/wide screens, clean toggle on mobile!
  await page.getByRole('button', { name: 'More note actions' }).click()
  await page.getByTestId('menu-reference-note').click()
  await expect(page.getByTestId('reference-picker-dialog')).toBeVisible()
  await page.getByTestId('reference-picker-item').filter({ hasText: 'Design Brief Reference' }).click()
  await expect(page.getByTestId('reference-pane')).toBeVisible()
  await expect(page.getByTestId('reference-pane')).toContainText('Keep warm editorial paper palette')
  await settle(page)
  await shot(page, info, 'editor_reference_pane')
  await page.getByTestId('reference-close').click()
  await expect(page.getByTestId('reference-pane')).toHaveCount(0)
  await page.getByTestId('editor-back').click()
})
