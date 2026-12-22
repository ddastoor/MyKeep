import { expect, test } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, shot } from './helpers'

test('Unsaved changes in EDIT mode prompt Save / Discard / Keep editing on Escape, Back, and backdrop click @visual', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Project Notes', 'Original saved line')

  // Open note -> EDIT -> modify text.
  await card(page, 'Project Notes').click()
  await page.getByTestId('mode-edit').click()
  await expect(page.getByTestId('note-editor')).toHaveAttribute('data-mode', 'edit')
  await page.getByTestId('editor-title').fill('Project Notes (Edited)')

  // 1. Escape in EDIT mode opens Unsaved changes dialog -> capture visual & layout check across all 6 viewports!
  await page.keyboard.press('Escape')
  const dlg = page.getByTestId('unsaved-changes-dialog')
  await expect(dlg).toBeVisible()
  await shot(page, info, 'unsaved_changes_dialog')

  // 2. Keep editing dismisses the dialog and keeps our unsaved edit intact.
  await page.getByTestId('unsaved-cancel').click()
  await expect(dlg).toHaveCount(0)
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-title')).toHaveValue('Project Notes (Edited)')

  // 3. Back button -> Discard closes without saving and leaves original note untouched!
  await page.getByTestId('editor-back').click()
  await expect(dlg).toBeVisible()
  await page.getByTestId('unsaved-discard').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await expect(card(page, 'Project Notes')).toBeVisible()
  await expect(card(page, 'Project Notes (Edited)')).toHaveCount(0)

  // 4. Re-open -> edit -> Back -> Save persists the edit and closes cleanly!
  await card(page, 'Project Notes').click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('editor-title').fill('Project Notes (Saved)')
  await page.getByTestId('editor-back').click()
  await expect(dlg).toBeVisible()
  await page.getByTestId('unsaved-save').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await expect(card(page, 'Project Notes (Saved)')).toBeVisible()
})

test('No prompt when reverting edits, after READ/Ctrl+S save, or on empty new note; Discard deletes unsaved new note', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Clean Exit Note', 'Keep me')

  // 1. Edit then revert back to original -> Escape exits immediately with NO prompt!
  await card(page, 'Clean Exit Note').click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('editor-title').fill('Temp change')
  await page.getByTestId('editor-title').fill('Clean Exit Note')
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('unsaved-changes-dialog')).toHaveCount(0)
  await expect(page.getByTestId('note-editor')).toHaveCount(0)

  // 2. Edit then Ctrl+S -> saves immediately, so Escape exits cleanly with NO prompt!
  await card(page, 'Clean Exit Note').click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('editor-title').fill('Saved via Ctrl+S')
  await page.keyboard.press('Control+s')
  await expect(page.locator('.toast').last()).toContainText('Saved')
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('unsaved-changes-dialog')).toHaveCount(0)
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await expect(card(page, 'Saved via Ctrl+S')).toBeVisible()

  // 3. Edit then tap READ -> saves immediately and stays in READ; Back exits with NO prompt!
  await card(page, 'Saved via Ctrl+S').click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('editor-title').fill('Saved via READ')
  await page.getByTestId('mode-read').click()
  await expect(page.getByTestId('read-title')).toHaveText('Saved via READ')
  await page.getByTestId('editor-back').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await expect(card(page, 'Saved via READ')).toBeVisible()

  // 4. Backdrop click on desktop/tablet (where editor is modal over backdrop) triggers the prompt!
  if (info.project.name.startsWith('desktop') || info.project.name === 'tablet') {
    await card(page, 'Saved via READ').click()
    await page.getByTestId('mode-edit').click()
    await page.getByTestId('editor-title').fill('Backdrop test')
    await page.locator('.editor-wrap').click({ position: { x: 8, y: 8 } })
    await expect(page.getByTestId('unsaved-changes-dialog')).toBeVisible()
    await checkLayout(page, 'unsaved_changes_backdrop')
    await page.getByTestId('unsaved-discard').click()
    await expect(page.getByTestId('note-editor')).toHaveCount(0)
    await expect(card(page, 'Saved via READ')).toBeVisible()
  }

  // 5. Brand-new note with typed text -> Escape -> Discard deletes the unsaved note cleanly (no blank card left)!
  await page.getByTestId('take-note').click()
  await page.getByTestId('editor-title').fill('Throwaway new note')
  await page.keyboard.press('Escape')
  await expect(page.getByTestId('unsaved-changes-dialog')).toBeVisible()
  await page.getByTestId('unsaved-discard').click()
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await expect(page.getByTestId('note-card')).toHaveCount(1)
})
