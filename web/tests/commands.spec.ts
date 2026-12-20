import { expect, test } from '@playwright/test'
import { readFileSync } from 'node:fs'
import { fresh, newTextNote, shot } from './helpers'

// Search everywhere: the search bar finds commands (screens, actions, settings) as well as notes.

const catalog = JSON.parse(readFileSync(new URL('../../testdata/commands.json', import.meta.url), 'utf8')) as { commands: { title: string; keywords: string[]; platforms?: string[] }[] }
const norm = (s: string) => s.toLowerCase().replace(/[’‘]/g, "'").replace(/…/g, '').replace(/\s+/g, ' ').trim()
const names = new Set(catalog.commands.filter((c) => !c.platforms || c.platforms.includes('web')).flatMap((c) => [c.title, ...c.keywords]).map(norm))

test('search bar runs commands with the keyboard and shows their shortcuts', async ({ page }, info) => {
  await fresh(page)
  await newTextNote(page, 'Dark chocolate cake', 'Melt the chocolate.')
  const search = page.locator('#search')
  await search.fill('dark')
  const rows = page.getByTestId('command-row')
  await expect(rows.first()).toContainText('Theme: Dark')
  await expect(page.getByTestId('search-note-row').first()).toContainText('Dark chocolate cake')
  await shot(page, info, 'search_everywhere')
  await search.press('ArrowDown')
  await search.press('Enter')
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  await expect(search).toHaveValue('')

  // Shortcut hints, and "> " for commands only (the notes list ignores it).
  await search.fill('> new check')
  await expect(rows.first()).toContainText('New checklist')
  await expect(rows.first().locator('kbd')).toHaveText('l')
  await expect(page.getByTestId('search-note-row')).toHaveCount(0)
  await search.press('Enter')
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.getByTestId('editor-back').click()

  // Go to a screen.
  await search.fill('kanban')
  await page.getByTestId('command-row').filter({ hasText: 'Kanban board' }).click()
  await expect(page).toHaveURL(/#\/organise\/board/)

  // Plain Enter still just searches notes. Move the mouse off the list first: the pointer left
  // where the Kanban row was clicked would otherwise highlight a row, and Enter would run it.
  await page.mouse.move(0, 0)
  await search.fill('chocolate')
  // Wait for the list to follow the new words, so Enter doesn't land on the previous query's command.
  await expect(page.getByTestId('search-note-row').first()).toContainText('Dark chocolate cake')
  await expect(page.getByTestId('command-row').filter({ hasText: 'Kanban board' })).toHaveCount(0)
  await search.press('Enter')
  await expect(page).toHaveURL(/#\/notes/)
  await expect(page.getByTestId('note-card')).toHaveCount(1)
})

test('Ctrl+K and Ctrl+Shift+A find commands too', async ({ page, isMobile }) => {
  test.skip(isMobile, 'hardware keyboard')
  await fresh(page)
  await page.keyboard.press('Control+Shift+A')
  await expect(page.getByTestId('quick-switcher')).toBeVisible()
  await expect(page.getByTestId('switcher-input')).toHaveValue('>')
  await page.getByTestId('switcher-input').fill('> trash')
  await page.getByTestId('switcher-input').press('Enter')
  await expect(page).toHaveURL(/#\/trash/)
  await page.keyboard.press('Control+K')
  await page.getByTestId('switcher-input').fill('statistics')
  await expect(page.getByTestId('switcher-command').first()).toContainText('Statistics')
  await page.getByTestId('switcher-command').first().click()
  await expect(page).toHaveURL(/#\/stats/)
})

test('Ctrl+K: typos find commands, shown apart from notes', async ({ page, isMobile }, info) => {
  test.skip(isMobile, 'hardware keyboard')
  await fresh(page)
  await newTextNote(page, 'HP all in one info', 'imported from the old laptop')
  await page.keyboard.press('Control+K')
  await page.getByTestId('switcher-input').fill('imort keep')
  const list = page.locator('#switcher-list')
  await expect(page.getByTestId('switcher-command').first()).toContainText('Import from Google Keep')
  await expect(page.getByTestId('switcher-command').first()).toContainText('command')
  await page.getByTestId('switcher-input').fill('import')
  await expect(list.locator('.se-section').first()).toHaveText('Commands')
  await expect(list.locator('.se-section').nth(1)).toHaveText('Notes')
  await shot(page, info, 'switcher_commands_and_notes')
  // A note whose title has the text comes before weak command matches.
  await page.getByTestId('switcher-input').fill('hp all')
  await expect(page.getByTestId('switcher-row').first()).toBeVisible()
  await page.getByTestId('switcher-input').press('Enter')
  await expect(page.getByTestId('note-editor')).toBeVisible()
})

test('every menu and create-menu entry can be found in the search bar', async ({ page, isMobile }) => {
  test.skip(!isMobile, 'the phone drawer lists every page and action')
  await fresh(page)
  await page.getByTestId('menu-button').click()
  const labels = (await page.getByTestId('drawer').locator('.drawer-item').allInnerTexts()).map(norm)
  await page.keyboard.press('Escape')
  await page.locator('.scrim').click({ force: true }).catch(() => {})
  await page.getByTestId('fab').click()
  labels.push(...(await page.getByRole('menuitem').allInnerTexts()).map(norm))
  const tagNames = new Set<string>() // tags in the drawer are notes filters, not commands
  const missing = labels.filter((l) => l && !tagNames.has(l) && !names.has(l))
  expect(missing, 'add these to testdata/commands.json (title or keyword)').toEqual([])
  expect(labels.length).toBeGreaterThan(30)
})
