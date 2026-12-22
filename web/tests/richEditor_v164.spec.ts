import { expect, test } from '@playwright/test'
import { checkLayout, fresh, settle, shot } from './helpers'

test('Rich text editor edits notes without raw Markdown and converts cleanly to Markdown @visual', async ({ page }, info) => {
  await fresh(page)

  // Seed a rich Markdown note like Nitesh Patidar via Raw Markdown toggle, then switch back to Rich Text.
  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('rich-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Nitesh Patidar')

  // Switch to Markdown briefly to seed an existing multi-tag Markdown note, then return to Rich Text.
  await page.getByTestId('toggle-raw-markdown').click()
  await page.getByTestId('editor-body').fill([
    'https://patidarfinancialfreedom.com/',
    '',
    '## From the web',
    '- **Firm Name:** Patidar Financial Freedom',
    '- **AMFI Registration:** *Verified* and <u>active</u>',
    '- [ ] Review ~~old~~ ==priority== `ARN-364941`',
    '> Goal-led planning for long-term wealth.',
  ].join('\n'))
  await page.getByTestId('toggle-raw-markdown').click()

  // In Rich Text mode: ZERO raw Markdown syntax (##, **, ~~, ==, <u>, - [ ]) visible!
  const rich = page.getByTestId('rich-editor')
  await expect(rich).toBeVisible()
  await expect(rich).toContainText('From the web')
  await expect(rich).toContainText('Firm Name: Patidar Financial Freedom')
  await expect(rich).not.toContainText('## From the web')
  await expect(rich).not.toContainText('**Firm Name:**')
  await expect(rich).not.toContainText('<u>active</u>')
  await expect(rich).not.toContainText('==priority==')
  await expect(rich.locator('strong')).toContainText(['Firm Name:'])
  await expect(rich.locator('em')).toContainText(['Verified'])
  await expect(rich.locator('u')).toContainText(['active'])
  await expect(rich.locator('del')).toContainText(['old'])
  await expect(rich.locator('mark')).toContainText(['priority'])
  await expect(rich.locator('code')).toContainText(['ARN-364941'])
  await expect(rich.locator('.rich-quote')).toContainText('Goal-led planning')

  await settle(page)
  await shot(page, info, 'rich_editor_note')

  // Tick interactive checkbox right inside the rich editor -> converts to - [x] in Markdown!
  const taskCb = rich.locator('input[type="checkbox"]').first()
  await taskCb.check()
  await expect(taskCb).toBeChecked()

  // Insert a horizontal divider and a hyperlink via the Rich Formatting toolbar!
  await page.getByTestId('format-divider').click()
  await page.getByTestId('format-link').click()
  await expect(page.getByTestId('rich-link-dialog')).toBeVisible()
  await page.getByTestId('rich-link-label').fill('AMFI Portal')
  await page.getByTestId('rich-link-url').fill('amfiindia.com')
  await checkLayout(page, 'rich_link_dialog')
  await page.getByTestId('rich-link-save').click()
  await expect(rich.locator('a')).toContainText('AMFI Portal')

  // Toggle to Markdown source view to verify every rich action converted to clean canonical Markdown!
  await page.getByTestId('toggle-raw-markdown').click()
  const rawVal = await page.getByTestId('editor-body').inputValue()
  expect(rawVal).toContain('## From the web')
  expect(rawVal).toContain('- **Firm Name:** Patidar Financial Freedom')
  expect(rawVal).toContain('- [x] Review ~~old~~ ==priority== `ARN-364941`')
  expect(rawVal).toContain('---')
  expect(rawVal).toContain('[AMFI Portal](https://amfiindia.com)')

  // Switch back to Rich Text, then to READ mode -> verify every tag renders cleanly in READ mode too!
  await page.getByTestId('toggle-raw-markdown').click()
  await page.getByTestId('mode-read').click()
  const readBody = page.getByTestId('read-body')
  await expect(readBody).toBeVisible()
  await expect(readBody.locator('h3, h2')).toContainText(['From the web'])
  await expect(readBody.locator('strong')).toContainText(['Firm Name:'])
  await expect(readBody.locator('u')).toContainText(['active'])
  await expect(readBody.locator('mark')).toContainText(['priority'])
  await expect(readBody.locator('a').filter({ hasText: 'AMFI Portal' })).toHaveAttribute('href', 'https://amfiindia.com')
  await checkLayout(page, 'rich_read_mode')
  await page.getByTestId('editor-back').click()
})

test('Rich text editor live typing shortcuts, Enter list continuation, and formatting buttons work smoothly', async ({ page }) => {
  await fresh(page)

  await page.getByTestId('take-note').click()
  await expect(page.getByTestId('rich-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Rich Shortcuts Demo')

  // Type live heading shortcut "# " -> auto-converts to H1!
  const firstBlock = page.getByTestId('editor-body')
  await firstBlock.click()
  await page.keyboard.type('# Welcome')
  await expect(page.getByTestId('rich-block-0')).toHaveClass(/rich-h1/)
  await expect(page.getByTestId('rich-block-0')).toContainText('Welcome')

  // Press Enter -> creates Paragraph; type "- " -> auto-converts to Bullet!
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('rich-block-1')).toBeVisible()
  await page.keyboard.type('- First bullet')
  await expect(page.getByTestId('rich-block-1')).toHaveAttribute('data-block-type', 'BULLET')

  // Press Enter -> automatically continues bullet list!
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('rich-block-2')).toBeVisible()
  await page.keyboard.type('Second bullet')
  await expect(page.getByTestId('rich-block-2')).toHaveAttribute('data-block-type', 'BULLET')

  // Toggle Bold on collapsed cursor -> next typed text is bold!
  await page.keyboard.type(' ')
  await page.getByTestId('format-bold').click()
  await page.keyboard.type('important')
  await expect(page.getByTestId('rich-block-2').locator('strong')).toContainText('important')

  // Switch to Markdown view and verify exact generated Markdown!
  await page.getByTestId('toggle-raw-markdown').click()
  const md = await page.getByTestId('editor-body').inputValue()
  expect(md).toBe('# Welcome\n- First bullet\n- Second bullet **important**')
  await page.getByTestId('mode-read').click()
  await page.getByTestId('editor-back').click()
})

test('Checklist edit mode shows full multiline items cleanly with generous width on mobile and desktop @visual', async ({ page }, info) => {
  await fresh(page)

  const long1 = 'When I press back from an open note it should save the note automatically if there are any changes.'
  const long2 = 'Editing a list note in edit mode should show the whole multi-line text comfortably just like read-only mode, never clipped to a single line.'

  await page.getByTestId('new-checklist').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-title').fill('Checklist Multiline Polish')
  const firstArea = page.locator('.cl-item textarea').first()
  await firstArea.fill(long1)
  await page.getByTestId('checklist-add').click()
  const secondArea = page.locator('.cl-item textarea').nth(1)
  await secondArea.fill(long2)
  await page.getByTestId('mode-read').click()
  await expect(page.getByTestId('checklist')).toContainText(long1)

  // Switch back to EDIT mode and verify full multiline rendering without clipping.
  await page.getByTestId('mode-edit').click()
  const ta = page.locator('.cl-item textarea').nth(1)
  await expect(ta).toHaveValue(long2)
  const metrics = await ta.evaluate((el) => {
    const parent = el.closest('.checklist')!.getBoundingClientRect()
    const r = el.getBoundingClientRect()
    return {
      widthRatio: r.width / parent.width,
      height: r.height,
      scrollHeight: el.scrollHeight,
      clientHeight: el.clientHeight,
    }
  })
  expect(metrics.widthRatio).toBeGreaterThan(0.68)
  expect(metrics.scrollHeight).toBeLessThanOrEqual(metrics.clientHeight + 3)
  await shot(page, info, 'checklist_multiline_edit')
  await page.getByTestId('editor-back').click()
})
