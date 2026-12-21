import { expect, test, type Page } from '@playwright/test'
import AxeBuilder from '@axe-core/playwright'
import { checkLayout, fresh, newTextNote, settle, shot } from './helpers'

async function grantCalendarSession(page: Page) {
  await page.addInitScript(() => {
    localStorage.setItem('mykeep.clientId', 'test-client.apps.googleusercontent.com')
    sessionStorage.setItem('mykeep.token', JSON.stringify({
      value: 'fake-cal-token',
      expiresAt: Date.now() + 3_600_000,
      scopes: ['https://www.googleapis.com/auth/calendar.readonly'],
    }))
  })
}

function makeDenseMeetings(now: number) {
  const min = 60_000
  return {
    items: [
      // All-day and cancelled events MUST be ignored.
      { id: 'allday', summary: 'Public Holiday', start: { date: '2026-05-10' }, end: { date: '2026-05-11' } },
      { id: 'cancelled', summary: 'Cancelled Sync', status: 'cancelled', start: { dateTime: new Date(now + 10 * min).toISOString() }, end: { dateTime: new Date(now + 40 * min).toISOString() } },
      // Ongoing meeting (NOW) with long title, long location, HTML description & attendees.
      {
        id: 'now-1',
        summary: 'Quarterly Architecture & Cross-Platform Accessibility Review with Engineering Leadership',
        location: 'Building 4, Conference Room Sequoia · https://meet.google.com/abc-defg-hij',
        description: '<p>Review layout checks &amp; mobile scroll</p><ul><li>Verify narrow 320px screens</li><li>Confirm desktop measure</li></ul>',
        start: { dateTime: new Date(now - 15 * min).toISOString() },
        end: { dateTime: new Date(now + 45 * min).toISOString() },
        attendees: [{ displayName: 'Maya Patel' }, { email: 'sam@example.com' }, { displayName: 'Alex Rivera' }],
      },
      // Recently ended (JUST ENDED) — should sort after upcoming!
      {
        id: 'ended-1',
        summary: 'Morning Standup',
        location: 'Huddle Space A',
        start: { dateTime: new Date(now - 75 * min).toISOString() },
        end: { dateTime: new Date(now - 45 * min).toISOString() },
        attendees: [{ displayName: 'Maya Patel' }],
      },
      // 10 upcoming meetings so the list definitely overflows vertically and tests scrolling.
      ...Array.from({ length: 10 }, (_, i) => ({
        id: `up-${i + 1}`,
        summary: `Upcoming Planning Session ${i + 1}: Detailed Roadmap & Milestones Follow-up`,
        location: i % 2 === 0 ? `Room ${100 + i} · North Wing` : '',
        description: `Agenda item for session ${i + 1}`,
        start: { dateTime: new Date(now + (30 + i * 45) * min).toISOString() },
        end: { dateTime: new Date(now + (60 + i * 45) * min).toISOString() },
        attendees: [{ displayName: 'Team Member' }],
      })),
    ],
  }
}

test('meeting notes from Calendar: connect screen, dense scrollable list, note creation, empty and error states @visual', async ({ page }, info) => {
  // 1. Unauthenticated state shows plain privacy prompt and Allow calendar access button.
  await fresh(page)
  await page.goto('./#/meeting_notes')
  await expect(page.getByTestId('meeting-notes-connect')).toBeVisible()
  await expect(page.getByTestId('meeting-notes-grant')).toBeVisible()
  await checkLayout(page, 'meeting_notes_connect')

  // 2. Authenticated with 12 dense meetings (+ cancelled/all-day filtered out).
  await grantCalendarSession(page)
  const now = Date.now()
  let mode: 'dense' | 'empty' | 'error' = 'dense'
  await page.route('https://www.googleapis.com/**', (route) => {
    const url = route.request().url()
    if (url.includes('/calendar/v3/calendars/primary/events')) {
      if (mode === 'error') return route.fulfill({ status: 500, contentType: 'application/json', body: JSON.stringify({ error: { message: 'Calendar unavailable' } }) })
      if (mode === 'empty') return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ items: [] }) })
      return route.fulfill({ contentType: 'application/json', body: JSON.stringify(makeDenseMeetings(now)) })
    }
    return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ files: [] }) })
  })

  await page.reload()
  await expect(page.getByTestId('meeting-notes-list')).toBeVisible()
  const cards = page.getByTestId('meeting-event')
  // 1 ongoing + 10 upcoming + 1 ended = 12 (all-day and cancelled filtered out).
  await expect(cards).toHaveCount(12)
  // Ranking: NOW first, then UP NEXT, then JUST ENDED last.
  await expect(cards.first()).toContainText('NOW')
  await expect(cards.first()).toContainText('Quarterly Architecture')
  await expect(cards.nth(1)).toContainText('UP NEXT')
  await expect(cards.last()).toContainText('JUST ENDED')
  await expect(cards.last()).toContainText('Morning Standup')

  // Check layout, overflow, clipping, and capture visual screenshot across all viewports.
  await shot(page, info, 'meeting_notes')

  // Verify automatic vertical scrolling reaches the bottom card cleanly on every viewport.
  await cards.last().scrollIntoViewIfNeeded()
  await expect(cards.last()).toBeInViewport()

  // Accessibility check (WCAG 2.1 AA) on desktop.
  if (info.project.name === 'desktop') {
    const a11y = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze()
    expect(a11y.violations).toEqual([])
  }

  // Click the ongoing meeting to create a pre-filled meeting note and open it in edit mode.
  await cards.first().scrollIntoViewIfNeeded()
  await cards.first().click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-title')).toHaveValue(/Meeting — Quarterly Architecture/)
  const rich = page.getByTestId('rich-editor')
  await expect(rich).toBeVisible()
  await expect(rich).toContainText('Building 4, Conference Room Sequoia')
  await expect(rich).toContainText('Maya Patel')
  await expect(rich).toContainText('Review layout checks & mobile scroll')
  await page.getByTestId('toggle-raw-markdown').click()
  const body = await page.getByTestId('editor-body').inputValue()
  expect(body).toContain('**When:**')
  expect(body).toContain('**Where:** Building 4, Conference Room Sequoia')
  expect(body).toContain('## Attendees')
  expect(body).toContain('- Maya Patel')
  expect(body).toContain('- sam@example.com')
  expect(body).toContain('## Agenda')
  expect(body).toContain('- Review layout checks & mobile scroll')
  expect(body).toContain('- Verify narrow 320px screens')
  expect(body).toContain('## Decisions')
  expect(body).toContain('## Action items')
  await page.getByTestId('editor-back').click()

  // 3. Empty state.
  mode = 'empty'
  await page.goto('./#/meeting_notes')
  await expect(page.getByTestId('meeting-notes-empty')).toBeVisible()
  await expect(page.getByTestId('meeting-notes-empty')).toContainText('No meetings now or in the next 12 hours.')
  await checkLayout(page, 'meeting_notes_empty')

  // 4. Error state and retry.
  mode = 'error'
  await page.getByTestId('meeting-notes-check-again').click()
  await expect(page.getByTestId('meeting-notes-error')).toBeVisible()
  await checkLayout(page, 'meeting_notes_error')
})

test('AI colour filter view (?color=YELLOW) filters notes and clears cleanly', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Sunflowers', 'Bright yellow note')
  // Give Sunflowers the Yellow colour.
  await page.getByTestId('note-card').filter({ hasText: 'Sunflowers' }).click()
  await page.getByTestId('mode-edit').click()
  await page.getByTestId('tool-color').click()
  await page.getByRole('radio', { name: 'Buttercream' }).click()
  await page.getByTestId('editor-back').click()
  await newTextNote(page, 'Plain Paper Note', 'Default colour note')
  await expect(page.getByTestId('note-card')).toHaveCount(2)

  // Open the colour-filtered view (what AI filter_by_color navigates to).
  await page.evaluate(() => { location.hash = '#/notes?color=YELLOW' })
  await expect(page.getByTestId('color-filter')).toContainText('Buttercream')
  await expect(page.getByTestId('note-card')).toHaveCount(1)
  await expect(page.getByTestId('note-card').first()).toContainText('Sunflowers')
  await checkLayout(page, 'notes_color_filtered')

  // Clear the colour filter (what filter_by_color("all") navigates to).
  await page.evaluate(() => { location.hash = '#/notes?color=' })
  await expect(page.getByTestId('color-filter')).toContainText('Colors')
  await expect(page.getByTestId('note-card')).toHaveCount(2)
})

test('AI capture dispatch opens sketch, voice, scan, photo and video dialogs cleanly', async ({ page }) => {
  await fresh(page)
  const cases: { action: string; testId: string; modeChip?: string }[] = [
    { action: 'sketch', testId: 'drawing-dialog' },
    { action: 'voice', testId: 'voice-dialog' },
    { action: 'scan', testId: 'scan-dialog' },
    { action: 'photo', testId: 'webcam-dialog', modeChip: 'camera-mode-photo' },
    { action: 'video', testId: 'webcam-dialog', modeChip: 'camera-mode-video' },
  ]
  for (const { action, testId, modeChip } of cases) {
    await page.evaluate((a) => window.dispatchEvent(new CustomEvent('mykeep:capture', { detail: { action: a } })), action)
    const dlg = page.getByTestId(testId)
    await expect(dlg, `capture action ${action}`).toBeVisible()
    if (modeChip) await expect(dlg.getByTestId(modeChip)).toHaveAttribute('aria-pressed', 'true')
    await checkLayout(page, `capture_${action}`)
    await dlg.getByRole('button', { name: 'Close' }).click()
    await expect(dlg).toHaveCount(0)
  }
})

test('wide-screen typography and reading measure keeps long prose readable without overflow @visual', async ({ page }, info) => {
  test.skip(info.project.name !== 'desktop' && info.project.name !== 'desktop-dark', 'wide-screen reading measure applies at >=1100px')
  await fresh(page)
  const longProse = Array.from({ length: 6 }, () =>
    'Editorial typography works best when each line holds roughly sixty to seventy characters so the eye glides smoothly from one line to the next without losing its place across a wide monitor.'
  ).join('\n\n')
  await newTextNote(page, 'Wide Screen Reading Measure Test', longProse)
  await page.getByTestId('note-card').filter({ hasText: 'Wide Screen Reading Measure Test' }).click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await settle(page)
  await checkLayout(page, 'wide_screen_reading_measure')
  const mdWidth = await page.locator('.editor-scroll .md').first().evaluate((el) => el.getBoundingClientRect().width)
  expect(mdWidth).toBeGreaterThan(320)
  expect(mdWidth).toBeLessThanOrEqual(760)
  await page.getByTestId('editor-back').click()
})
