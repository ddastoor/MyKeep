import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle } from './helpers'

/** Answers Gemini calls in order with the given replies; model listing (Test key) always works. */
async function mockGemini(page: Page, replies: unknown[]) {
  const sent: any[] = []
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') {
      await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } })
      return
    }
    sent.push(req.postDataJSON())
    await route.fulfill({ json: replies.shift() ?? { candidates: [{ content: { parts: [{ text: 'OK' }] } }] } })
  })
  return sent
}
const fn = (name: string, args: unknown) => ({ candidates: [{ content: { parts: [{ functionCall: { name, args } }] } }] })
const text = (t: string) => ({ candidates: [{ content: { parts: [{ text: t }] } }] })

async function addKey(page: Page) {
  await page.goto('./#/ai')
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await expect(page.getByTestId('ai-get-key')).toHaveAttribute('href', 'https://aistudio.google.com/apikey')
  await page.getByTestId('ai-key').fill('AIzaTestKey1234567890')
  await page.getByTestId('ai-test').click()
  await expect(page.getByTestId('ai-test-result')).toContainText('The key works')
  await page.getByTestId('ai-new-password').fill('secret123')
  await page.getByTestId('ai-new-password2').fill('secret123')
  await page.getByTestId('ai-save').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()
}

test('AI stays hidden without a key', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Plain', 'Nothing AI here')
  await card(page, 'Plain').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('editor-ai')).toHaveCount(0)
})

test('Ctrl+J opens the AI assistant (Add an AI key first), also from a note; the mic dictates', async ({ page }) => {
  // A stand-in for the browser's speech recognition that "hears" two phrases.
  await page.addInitScript(() => {
    class FakeRec {
      continuous = false; interimResults = false; lang = ''
      onresult: ((e: unknown) => void) | null = null; onend: (() => void) | null = null; onerror: (() => void) | null = null
      start() {
        const said = (t: string, isFinal: boolean) => Object.assign([{ 0: { transcript: t }, isFinal }], {})
        setTimeout(() => this.onresult?.({ resultIndex: 0, results: said('remind me', false) }), 50)
        setTimeout(() => this.onresult?.({ resultIndex: 0, results: said('remind me to call mum', true) }), 100)
      }
      stop() { this.onend?.() }
    }
    Object.assign(window, { SpeechRecognition: FakeRec, webkitSpeechRecognition: FakeRec })
  })
  await fresh(page)
  await page.keyboard.press('Control+j')
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await expect(page).toHaveURL(/#\/ai$/)

  // From inside a note: what was typed is kept, then the AI screen opens.
  await page.goto('./#/notes')
  await newTextNote(page, 'Groceries', 'Milk')
  await card(page, 'Groceries').click()
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await page.keyboard.press('Control+j')
  await expect(page.getByTestId('note-editor')).toHaveCount(0)
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await page.goto('./#/notes')
  await expect(card(page, 'Groceries')).toBeVisible()

  // The ? list names it.
  await page.keyboard.press('?')
  await expect(page.getByTestId('shortcuts-dialog')).toContainText('AI assistant')
  await page.keyboard.press('Control+j')
  await expect(page.getByTestId('shortcuts-dialog')).toHaveCount(0)
  await expect(page.getByTestId('ai-setup')).toBeVisible()

  // Dictation fills the message box.
  await mockGemini(page, [])
  await addKey(page)
  await page.getByTestId('ai-input').fill('Please')
  await page.getByTestId('ai-mic').click()
  await expect(page.getByTestId('ai-input')).toHaveValue('Please remind me to call mum')
  await page.getByTestId('ai-mic').click()
  await expect(page.getByTestId('ai-mic')).toHaveAttribute('aria-pressed', 'false')
})

test('prompt library: pick a group and a preset, and it is sent', async ({ page }) => {
  await fresh(page)
  const sent = await mockGemini(page, [text('Here is your briefing.')])
  await addKey(page)
  await page.getByTestId('ai-presets').click()
  const menu = page.getByTestId('ai-presets-menu')
  await expect(menu).toBeVisible()
  await menu.getByRole('tab', { name: 'Reminders' }).click()
  await menu.getByRole('menuitem', { name: 'Which reminders do I have coming up?' }).click()
  await expect(menu).toHaveCount(0)
  await expect(page.locator('.ai-bubble.user')).toHaveText('Which reminders do I have coming up?')
  await expect(page.getByTestId('ai-reply')).toContainText('Here is your briefing.')
  expect(JSON.stringify(sent[0])).toContain('Which reminders do I have coming up?')
  // Esc closes it without sending.
  await page.getByTestId('ai-presets').click()
  await expect(menu).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(menu).toHaveCount(0)
  // A preset that needs a name goes into the box to finish, unsent.
  await page.getByTestId('ai-presets').click()
  await menu.getByRole('tab', { name: 'People & family' }).click()
  await menu.getByRole('menuitem', { name: 'What do I know about …' }).click()
  await expect(page.getByTestId('ai-input')).toHaveValue('What do I know about ')
  await expect(page.getByTestId('ai-input')).toBeFocused()
  expect(sent.length).toBe(1)
})

test('prompt library editing: own groups and presets, edit, hide and show built-ins', async ({ page }) => {
  await fresh(page)
  const sent = await mockGemini(page, [text('Done.')])
  await addKey(page)
  await page.getByTestId('ai-presets').click()
  await page.getByTestId('ai-presets-edit').click()
  const ed = page.getByTestId('prompt-library-editor')
  await expect(ed).toBeVisible()

  // A new group, with a preset in it.
  await ed.getByTestId('plib-new-group').click()
  await ed.getByTestId('plib-new-group-name').fill('Work')
  await ed.getByTestId('plib-new-group-save').click()
  await ed.getByTestId('plib-text').fill('List my open work tasks')
  await ed.getByTestId('plib-save').click()
  const work = ed.locator('[data-group="Work"]')
  await expect(work.getByTestId('plib-item')).toHaveText('List my open work tasks')

  // Edit it, then edit a built-in (which hides it and keeps your copy).
  await work.getByTestId('plib-edit').click()
  await ed.getByTestId('plib-text').fill('List my open work tasks by project')
  await ed.getByTestId('plib-save').click()
  await expect(work.getByTestId('plib-item')).toHaveText('List my open work tasks by project')
  const plan = ed.locator('[data-group="Plan my day"]')
  await plan.getByTestId('plib-item').filter({ hasText: "What's due today or overdue?" }).getByTestId('plib-edit').click()
  await ed.getByTestId('plib-text').fill("What's due today?")
  await ed.getByTestId('plib-save').click()
  await expect(plan).toContainText("What's due today? · yours")
  await expect(plan).not.toContainText('or overdue')

  // Hide a built-in, then bring it back from the hidden list.
  await plan.getByTestId('plib-item').filter({ hasText: 'What do I have to do this week?' }).getByTestId('plib-hide').click()
  await expect(plan).not.toContainText('What do I have to do this week?')
  await ed.getByTestId('plib-show-hidden').click()
  await expect(ed).toContainText('Hidden presets (2)')
  await ed.getByRole('button', { name: 'Show', exact: true }).first().click()
  await expect(ed).toContainText('Hidden presets (1)')

  // The picker shows the changes; picking your own preset sends it.
  await ed.getByRole('button', { name: 'Done', exact: true }).click()
  await page.getByTestId('ai-presets').click()
  const menu = page.getByTestId('ai-presets-menu')
  await menu.getByRole('tab', { name: 'Work' }).click()
  await menu.getByRole('menuitem', { name: 'List my open work tasks by project' }).click()
  await expect(page.getByTestId('ai-reply')).toContainText('Done.')
  expect(JSON.stringify(sent[0])).toContain('List my open work tasks by project')

  // Deleting the group deletes its presets; the library survives a reload.
  await page.getByTestId('ai-presets').click()
  await page.getByTestId('ai-presets-edit').click()
  await work.getByTestId('plib-delete-group').click()
  await ed.getByTestId('plib-delete-group-ok').click()
  await expect(work).toHaveCount(0)
  await page.reload()
  await expect(page.getByTestId('ai-unlock').or(page.getByTestId('ai-chat'))).toBeVisible()
  if (await page.getByTestId('ai-unlock').isVisible()) {
    await page.getByTestId('ai-password').fill('secret123')
    await page.getByTestId('ai-unlock-submit').click()
  }
  await page.getByTestId('ai-presets').click()
  await page.getByTestId('ai-presets-edit').click()
  await expect(ed).toContainText("What's due today? · yours")
  await expect(ed).toContainText('Hidden presets (1)')
  await expect(work).toHaveCount(0)
})

test('assistant acts on a request, shows the note and can undo it', async ({ page }) => {
  await fresh(page)
  const sent = await mockGemini(page, [
    fn('create_note', { title: 'Beach packing', items: ['Towel', 'Sunscreen'], tags: ['Travel'] }),
    text('Made your packing list.'),
  ])
  await addKey(page)
  await page.getByTestId('ai-input').fill('Make a packing list for the beach')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Made your packing list.')
  await expect(page.getByTestId('ai-reply')).toContainText('Created “Beach packing”')
  await expect(page.getByTestId('ai-source')).toContainText('Beach packing')
  expect(sent[0].tools[0].functionDeclarations.map((f: any) => f.name)).toContain('create_note')
  expect(JSON.stringify(sent[1])).toContain('functionResponse')
  await settle(page)
  await page.getByTestId('ai-undo').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Undone')

  // The key locks on demand and the chat is wiped.
  await page.getByTestId('ai-lock').click()
  await expect(page.getByTestId('ai-unlock')).toBeVisible()
  await page.getByTestId('ai-password').fill('wrong')
  await page.getByTestId('ai-unlock-submit').click()
  await expect(page.getByRole('alert')).toContainText('Wrong password')
  await page.getByTestId('ai-password').fill('secret123')
  await page.getByTestId('ai-unlock-submit').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()
  await expect(page.getByTestId('ai-reply')).toHaveCount(0)
})

test('✨ in a note previews a result and replaces the text', async ({ page }) => {
  await fresh(page)
  await mockGemini(page, [{ candidates: [{ content: { parts: [{ text: '{"title":null,"text":"- Flights Friday\\n- Hotel booked","items":null,"tags":null,"reminders":null,"message":null}' }] } }] }])
  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Trip', 'We fly on Friday and the hotel is booked already, yay.')
  await card(page, 'Trip').click()
  await page.getByTestId('editor-ai').click()
  await expect(page.getByTestId('ai-note-dialog')).toBeVisible()
  await page.getByTestId('ai-preset-summarize').click()
  await expect(page.getByTestId('ai-note-result')).toContainText('Hotel booked')
  await page.getByTestId('ai-apply-replace').click()
  await expect(page.getByTestId('ai-note-dialog')).toHaveCount(0)
  await expect(page.getByTestId('note-editor')).toContainText('Flights Friday')
})

test('✨ Deeper insights in a note: unlocks, researches the web, masks details when asked, and adds facts, links and to-dos', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Beach packing', 'Sunscreen, towel, hat')
  await newTextNote(page, 'Goa trip', 'Flights on 12 March 2099. Pay the hotel deposit. Hotel phone +91 98765 43210.')
  // Without a key the panel has no AI button.
  await card(page, 'Goa trip').click()
  await page.getByTestId('note-insights').locator('summary').click()
  await expect(page.getByTestId('related-notes').or(page.getByText('No similar notes found.'))).toBeVisible()
  await expect(page.getByTestId('deep-insights')).toHaveCount(0)
  await page.getByTestId('editor-back').click()

  const answer = {
    summary: 'Plans for a beach trip to Goa in March; the hotel is on [phone 1].', kind: 'event',
    facts: [{ label: 'Best time to visit', value: 'November to March' }],
    links: [{ title: 'Goa Tourism', url: 'https://goa-tourism.com/', why: 'official guide' }, { title: 'Invented', url: 'https://not-searched.example/' }],
    suggestions: [{ text: 'Check in online the day before', type: 'reminder', at: '2099-03-11T09:00' }],
    related: [{ id: 'n1', why: 'packing for the same trip' }],
    tags: ['Travel'],
    dates: [{ what: 'Flights', at: '2099-03-12T09:00' }],
    todos: ['Pay the hotel deposit'],
  }
  const sent = await mockGemini(page, [{ candidates: [{
    content: { parts: [{ text: 'Found it.\n```json\n' + JSON.stringify(answer) + '\n```' }] },
    groundingMetadata: { webSearchQueries: ['Goa March weather'], groundingChunks: [{ web: { uri: 'https://vertexaisearch.cloud.google.com/grounding-api-redirect/1', title: 'goa-tourism.com' } }], searchEntryPoint: { renderedContent: '<div>Goa March weather</div>' } },
  }] }])
  await addKey(page)
  await page.getByTestId('ai-lock').click()
  await page.goto('./#/notes')
  await card(page, 'Goa trip').click()
  await page.getByTestId('note-insights').locator('summary').click()
  // Masking is off unless turned on.
  await expect(page.getByTestId('deep-mask-toggle')).not.toBeChecked()
  await page.getByTestId('deep-mask-toggle').check()
  // Nothing is sent until the button is pressed; a locked key asks for the password first.
  await page.getByTestId('deep-insights-run').click()
  expect(sent).toHaveLength(0)
  await page.getByTestId('ai-password').fill('secret123')
  await page.getByTestId('ai-unlock-submit').click()
  await expect(page.getByTestId('deep-summary')).toHaveText('Plans for a beach trip to Goa in March; the hotel is on +91 98765 43210.')
  expect(sent).toHaveLength(1)
  expect(sent[0].tools).toEqual([{ google_search: {} }])
  expect(JSON.stringify(sent[0])).toContain('n1 | Beach packing | Sunscreen, towel, hat')
  expect(JSON.stringify(sent[0])).not.toContain('98765')
  await expect(page.getByTestId('deep-facts')).toContainText('November to March')
  await expect(page.getByTestId('deep-links')).toContainText('Goa Tourism')
  await expect(page.getByTestId('deep-links')).not.toContainText('Invented')
  await expect(page.getByTestId('deep-links').getByRole('link', { name: 'Goa Tourism' })).toHaveAttribute('href', 'https://goa-tourism.com/')
  await expect(page.getByTestId('deep-related')).toContainText('packing for the same trip')
  await page.getByTestId('deep-related').getByRole('button', { name: 'Link it' }).click()
  await expect(page.getByTestId('deep-related-linked')).toContainText('Linked')
  await expect(page.getByTestId('deep-related').getByRole('button', { name: 'Link it' })).toHaveCount(0)
  await expect(page.getByTestId('deep-suggestions')).toContainText('Check in online')
  await expect(page.getByTestId('deep-search-widget')).toBeVisible()
  await page.getByTestId('deep-sources').locator('summary').click()
  await expect(page.getByTestId('deep-sources')).toContainText('goa-tourism.com')
  await page.getByTestId('deep-sent').locator('summary').click()
  await expect(page.getByTestId('deep-sent')).toContainText('[phone 1]')
  await expect(page.getByTestId('deep-sent')).toContainText('1 detail masked')

  await page.getByTestId('deep-tags').getByRole('button', { name: 'Travel' }).click()
  await expect(page.getByTestId('deep-tags').getByRole('button', { name: 'Travel' })).toBeDisabled()
  await page.getByTestId('deep-set-reminder').click()
  await expect(page.getByTestId('deep-dates')).toContainText('Reminder set')
  await page.getByTestId('deep-add-all').click()
  await expect(page.getByTestId('deep-facts')).toContainText('Done')
  await page.getByTestId('deep-todos-add').click()
  await expect(page.getByTestId('deep-todos')).toContainText('Added.')
  await settle(page)
  await page.getByTestId('editor-back').click()
  await expect(card(page, 'Goa trip')).toContainText('Pay the hotel deposit')
  await expect(card(page, 'Goa trip')).toContainText('November to March')

  // Reopening the note keeps the locally saved Deeper Insights thread (with Done/Added states remembered),
  // and tapping Clear resets cleanly back to the fresh Deeper insights button.
  await card(page, 'Goa trip').click()
  await page.getByTestId('note-insights').locator('summary').click()
  await expect(page.getByTestId('deep-insights-result')).toBeVisible()
  await expect(page.getByTestId('deep-facts')).toContainText('Done')
  await expect(page.getByTestId('deep-followup-input')).toBeVisible()
  await page.getByTestId('deep-thread-clear').click()
  await expect(page.getByTestId('deep-insights-run')).toBeVisible()
})

test('✨ drafts an email with an Open in email link, and found dates go to Google Calendar', async ({ page }) => {
  await fresh(page)
  await mockGemini(page, [
    { candidates: [{ content: { parts: [{ text: '{"title":"Flat repairs","text":"Dear Mr Shah,\\n\\nThe tap is leaking.\\n\\nThanks,\\nDD","items":null,"tags":null,"reminders":null,"message":null}' }] } }] },
    { candidates: [{ content: { parts: [{ text: '{"title":null,"text":null,"items":null,"tags":null,"reminders":[{"what":"Plumber visit","at":"2031-03-04T10:00"}],"message":null}' }] } }] },
  ])
  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Landlord', 'Tell landlord the tap leaks. Plumber can come 4 March 2031 at 10.')
  await card(page, 'Landlord').click()
  await page.getByTestId('editor-ai').click()
  await expect(page.getByRole('heading', { name: 'Share' })).toBeVisible()
  await page.getByTestId('ai-preset-email').click()
  await expect(page.getByTestId('ai-note-result')).toContainText('The tap is leaking')
  await expect(page.getByTestId('ai-open-email')).toHaveAttribute('href', /^mailto:\?subject=Flat%20repairs&body=Dear/)
  await page.getByRole('button', { name: 'Discard' }).click()
  await page.getByTestId('ai-preset-dates').click()
  await expect(page.getByTestId('ai-add-calendar')).toHaveAttribute('href', /calendar\.google\.com.*dates=20310304T100000/)
})

test('✨ everyday helpers: bill due dates become reminder notes', async ({ page }) => {
  await fresh(page)
  const y = new Date().getFullYear() + 1
  await mockGemini(page, [{ candidates: [{ content: { parts: [{ text: JSON.stringify({ title: null, text: '- **Power company**: 1,200, due 10 Jan', items: null, tags: null, reminders: [{ what: 'Pay Power company (1,200)', at: `${y}-01-08T09:00` }, { what: 'Power company due today', at: `${y}-01-10T09:00` }], message: null }) }] } }] }])
  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Electricity bill', 'Amount due 1,200 by 10 January.')
  await card(page, 'Electricity bill').click()
  await page.getByTestId('editor-ai').click()
  await expect(page.getByRole('heading', { name: 'Everyday helpers' })).toBeVisible()
  await page.getByTestId('ai-preset-bills').click()
  await expect(page.getByTestId('ai-note-result')).toContainText('Power company')
  await expect(page.getByTestId('ai-set-reminder')).toHaveCount(2)
  await page.getByTestId('ai-reminder-notes').click()
  await expect(page.getByText('Added 2 reminder notes')).toBeVisible()
})

test('daily journal question becomes a journal note', async ({ page }) => {
  await fresh(page)
  await mockGemini(page, [])
  await addKey(page)
  const q = await page.getByTestId('ai-journal').locator('p').innerText()
  expect(q.endsWith('?')).toBe(true)
  await page.getByTestId('ai-journal-write').click()
  await expect(page.getByTestId('note-editor')).toContainText(q)
})

test('sensitive data alert offers to lock a note with a password, and can be dismissed', async ({ page }) => {
  await fresh(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Router', 'Wifi password: hunter22')
  await card(page, 'Router').click()
  // Without an AI key the alert stays hidden, like every AI feature.
  await expect(page.getByTestId('note-editor')).toBeVisible()
  await expect(page.getByTestId('sensitive-alert')).toHaveCount(0)
  await page.keyboard.press('Escape')
  await mockGemini(page, [])
  await addKey(page)
  await page.goto('./#/notes')
  await card(page, 'Router').click()
  await expect(page.getByTestId('sensitive-alert')).toContainText('a password or PIN')
  await page.getByTestId('sensitive-dismiss').click()
  await expect(page.getByTestId('sensitive-alert')).toHaveCount(0)
})

test('AI tools: a digest is saved as a note, auto-titles are approved and undone, smart search finds by date', async ({ page }) => {
  await fresh(page)
  // Answers each tool from what it was sent, so suggestions can use the real note ids.
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') { await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } }); return }
    const body = JSON.stringify(req.postDataJSON())
    let answer: unknown
    if (body.includes('weekly digest')) answer = { title: 'Weekly digest · this week', text: '## This week\n- Plumber and the car', items: null }
    else if (body.includes('have no title')) {
      const id = /\[([\w-]+)\] \(untitled\)/.exec(body)![1]
      answer = { suggestions: [{ action: 'title', ids: [id], value: 'Call the plumber', reason: 'About the plumber' }] }
    } else answer = { filters: { words: ['oil'], from: '2020-01-01', to: '2099-12-31', tag: null, type: null, where: 'notes' } }
    await route.fulfill({ json: { candidates: [{ content: { parts: [{ text: JSON.stringify(answer) }] } }] } })
  })
  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, '', 'ring the plumber about the dripping tap')
  await newTextNote(page, 'Car service', 'Oil change due')
  await page.goto('./#/ai')
  await page.getByTestId('ai-tools').click()
  await page.getByTestId('ai-tool-digest').click()
  await expect(page.getByTestId('ai-tool-result')).toContainText('Plumber and the car')
  await page.getByTestId('ai-tool-save').click()
  await expect(page.getByTestId('ai-tools-dialog')).toHaveCount(0)

  await page.getByTestId('ai-tools').click()
  await page.getByTestId('ai-tool-titles').click()
  await expect(page.getByTestId('ai-tool-suggestions')).toContainText('Call the plumber')
  await page.getByTestId('ai-tool-approve').click()
  await expect(page.getByTestId('ai-tool-suggestions')).toContainText('Done')
  await page.getByTestId('ai-tool-undo').click()
  await expect(page.getByTestId('ai-tool-body')).toContainText('Undone')
  await page.getByRole('button', { name: 'Back' }).click()

  await page.getByTestId('ai-tool-search').click()
  await page.getByTestId('ai-tool-input').fill('notes about the car')
  await page.getByTestId('ai-tool-run').click()
  await expect(page.getByTestId('ai-tool-hit')).toHaveCount(1)
  await expect(page.getByTestId('ai-tool-hit')).toContainText('Car service')
})

test('assistant plans, asks before merging, merges notes and can undo; skipped steps go on the wish list', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Paris ideas', 'Louvre on Monday')
  await newTextNote(page, 'Paris food', 'Try the crêpes')
  let round = 0
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') { await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } }); return }
    const body = req.postDataJSON()
    round++
    if (round === 1) { await route.fulfill({ json: fn('search_notes', { query: 'Paris' }) }); return }
    if (round === 2) {
      const res = body.contents.flatMap((c: any) => c.parts).find((p: any) => p.functionResponse).functionResponse.response
      ;(page as any).foundIds = res.result.notes.map((n: any) => n.id)
      await route.fulfill({ json: fn('plan_steps', { steps: [{ step: 'Merge the Paris notes', doable: true }, { step: 'Book a hotel', doable: false, why_not: 'the app can\'t book things' }] }) })
      return
    }
    if (round === 3) { await route.fulfill({ json: fn('merge_notes', { ids: (page as any).foundIds, title: 'Paris trip' }) }); return }
    await route.fulfill({ json: text('Merged them. Booking a hotel isn\'t something I can do; it is on your AI wish list.') })
  })
  await addKey(page)
  await page.getByTestId('ai-input').fill('Merge my Paris notes and book a hotel')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-approval')).toContainText('I can do 1 of 2 steps')
  await expect(page.getByTestId('ai-approval')).toContainText('✗ Book a hotel')
  await page.getByTestId('ai-approve').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Merged 2 notes into “Paris trip”')
  await expect(page.getByTestId('ai-approval')).toHaveCount(0)
  await settle(page)
  await page.getByTestId('ai-undo').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Undone')
  await page.getByTestId('ai-settings').click()
  await expect(page.getByTestId('ai-wishes')).toContainText('Book a hotel')
})

test('voice conversation: hears a request, sends it, reads the answer aloud and listens again', async ({ page }) => {
  await page.addInitScript(() => {
    const phrases = ['what is due today']
    class FakeRec {
      continuous = true; interimResults = false; lang = ''
      onresult: ((e: unknown) => void) | null = null; onend: (() => void) | null = null; onerror: (() => void) | null = null
      start() {
        const t = phrases.shift()
        ;(window as unknown as { listens: number }).listens = ((window as unknown as { listens?: number }).listens ?? 0) + 1
        setTimeout(() => {
          if (t) this.onresult?.({ resultIndex: 0, results: [{ 0: { transcript: t }, isFinal: true }] })
          this.onend?.()
        }, 50)
      }
      stop() { /* ends by itself */ }
    }
    const spoken: string[] = []
    Object.assign(window, {
      SpeechRecognition: FakeRec, webkitSpeechRecognition: FakeRec, spoken,
      SpeechSynthesisUtterance: class { text: string; lang = ''; onend?: () => void; onerror?: () => void; constructor(t: string) { this.text = t } },
    })
    Object.defineProperty(window, 'speechSynthesis', { configurable: true, value: { cancel() {}, speak(u: { text: string; onend?: () => void }) { spoken.push(u.text); setTimeout(() => u.onend?.(), 20) } } })
  })
  await fresh(page)
  const sent = await mockGemini(page, [text('Nothing is **due** today.')])
  await addKey(page)
  await page.getByTestId('ai-voice').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Nothing is due today.')
  await expect.poll(() => page.evaluate(() => (window as unknown as { spoken: string[] }).spoken)).toEqual(['Nothing is due today.'])
  expect(JSON.stringify(sent[0])).toContain('what is due today')
  // It listened again after speaking; hearing nothing twice turns it off.
  await expect(page.getByTestId('ai-voice')).toHaveAttribute('aria-pressed', 'false')
  expect(await page.evaluate(() => (window as unknown as { listens: number }).listens)).toBe(3)
})

test('Include locked notes is off by default and warns about privacy before turning on', async ({ page }) => {
  await fresh(page)
  await mockGemini(page, [])
  await addKey(page)
  const toggle = page.getByTestId('ai-include-locked')
  await expect(toggle).not.toBeChecked()
  await toggle.click()
  await expect(page.getByRole('dialog')).toContainText('Free API tiers may keep what you send')
  await page.getByRole('button', { name: 'Include them' }).click()
  await expect(toggle).toBeChecked()
  await page.getByTestId('ai-include-locked').click()
  await expect(toggle).not.toBeChecked()
})

test('prompt library: every app action has a preset, and search finds one', async ({ page }) => {
  await fresh(page)
  const sent = await mockGemini(page, [text('Done.')])
  await addKey(page)
  await page.getByTestId('ai-presets').click()
  await page.getByTestId('ai-presets-search').fill('empty my trash')
  await expect(page.getByTestId('ai-preset')).toHaveCount(1)
  await page.getByTestId('ai-preset').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Done.')
  expect(JSON.stringify(sent[0].contents)).toContain('Empty my trash')
  const names = sent[0].tools[0].functionDeclarations.map((f: any) => f.name)
  for (const t of ['checklist_tools', 'note_tools', 'tag_tools', 'trash_tools', 'note_history', 'open_screen']) expect(names).toContain(t)
})

test('AI settings: changing the thinking effort keeps the dialog working (no freeze)', async ({ page }) => {
  await fresh(page)
  const sent = await mockGemini(page, [text('Hi.')])
  await addKey(page)
  await page.getByTestId('ai-settings').click()
  const dialog = page.getByTestId('ai-settings-dialog')
  await expect(dialog).toBeVisible()
  // Focus the model menu first, as a person does, then change the effort twice.
  await page.getByTestId('ai-settings-model').focus()
  await page.getByTestId('ai-effort').selectOption('high')
  await expect(page.getByTestId('ai-effort')).toHaveValue('high')
  await page.getByTestId('ai-effort').selectOption('medium')
  await expect(page.getByTestId('ai-effort')).toHaveValue('medium')
  await expect(page.getByTestId('ai-settings-model')).toHaveValue('gemini-flash-latest')
  await page.getByRole('button', { name: 'Done' }).click()
  await expect(dialog).toHaveCount(0)
  await page.getByTestId('ai-input').fill('hello')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Hi.')
  expect(sent[0].generationConfig.thinkingConfig).toEqual({ thinkingLevel: 'medium' })
})

test('find notes, select them, summarise into one note, then choose to trash the originals', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Paris ideas', 'Louvre on Monday')
  await newTextNote(page, 'Paris food', 'Try the crêpes')
  let round = 0
  let ids: string[] = []
  let system = ''
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') { await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } }); return }
    const body = req.postDataJSON()
    round++
    if (round === 1) { await route.fulfill({ json: fn('search_notes', { query: 'Paris' }) }); return }
    if (round === 2) {
      ids = body.contents.flatMap((c: any) => c.parts).find((p: any) => p.functionResponse).functionResponse.response.result.notes.map((n: any) => n.id)
      await route.fulfill({ json: fn('show_notes', { ids }) })
      return
    }
    if (round === 3) { await route.fulfill({ json: text('Here are your Paris notes.') }); return }
    if (round === 4) {
      system = JSON.stringify(body.systemInstruction ?? body.system_instruction ?? '')
      await route.fulfill({ json: fn('summarize_notes', { ids, title: 'Paris summary', text: 'See the Louvre on Monday and try the crêpes.' }) })
      return
    }
    await route.fulfill({ json: text('Done: one summary note.') })
  })
  await addKey(page)
  await page.getByTestId('ai-input').fill('Show me notes about Paris')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-source')).toHaveCount(2)
  await page.getByTestId('ai-select-all').click()
  await expect(page.getByTestId('ai-selection')).toContainText('2 notes selected')
  await page.getByTestId('ai-selection').getByRole('button', { name: 'Summarise these into one note' }).click()
  await expect(page.getByTestId('ai-approval')).toContainText('Keep the 2 original notes?')
  expect(system).toContain('selected these 2 notes')
  await expect(page.getByTestId('ai-selection')).toHaveCount(0)
  await page.getByRole('button', { name: 'Move them to Trash' }).click()
  await expect(page.getByTestId('ai-reply').last()).toContainText('Wrote “Paris summary” from 2 notes')
  await expect(page.getByTestId('ai-reply').last()).toContainText('Moved 2 originals to the trash')
  await settle(page)
  await page.getByTestId('ai-undo').last().click()
  await expect(page.getByTestId('ai-reply').last()).toContainText('Undone')
})

test('AI settings: Change key replaces the key (paid or free) and Delete key removes it', async ({ page }) => {
  await fresh(page)
  await mockGemini(page, [])
  await addKey(page)
  await page.getByTestId('ai-settings').click()
  await page.getByTestId('ai-change-key').click()
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await page.getByTestId('ai-key').fill('AIzaPaidTierKey0987654321')
  await page.getByTestId('ai-test').click()
  await expect(page.getByTestId('ai-test-result')).toContainText('The key works')
  await page.getByTestId('ai-new-password').fill('secret456')
  await page.getByTestId('ai-new-password2').fill('secret456')
  await page.getByTestId('ai-save').click()
  await expect(page.getByTestId('ai-setup')).toHaveCount(0)
  await page.getByTestId('ai-settings').click()
  await page.getByTestId('ai-delete-key').click()
  await page.getByRole('button', { name: 'Delete', exact: true }).click()
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  expect(await page.evaluate(() => localStorage.getItem('mykeep-ai-key-v1'))).toBeNull()
})

test('AI settings: the Model menu lists every chat model the key can use, and takes a typed name', async ({ page }) => {
  await fresh(page)
  let lists = 0
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    if (route.request().method() === 'GET') {
      lists++
      const extra = lists > 1 ? [{ name: 'models/gemini-9-ultra', supportedGenerationMethods: ['generateContent'] }] : []
      await route.fulfill({ json: { models: [
        { name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] },
        { name: 'models/gemini-2.5-pro', supportedGenerationMethods: ['generateContent'] },
        { name: 'models/gemini-embedding-001', supportedGenerationMethods: ['embedContent'] },
        { name: 'models/gemini-2.5-flash-preview-tts', supportedGenerationMethods: ['generateContent'] },
        ...extra,
      ] } })
      return
    }
    await route.fulfill({ json: text('OK') })
  })
  await addKey(page)
  await page.getByTestId('ai-settings').click()
  const menu = page.getByTestId('ai-settings-model')
  await expect(menu.locator('option')).toHaveText(['gemini-flash-latest', 'gemini-2.5-pro', 'Other (type a name)…'])
  await expect(page.getByTestId('ai-models-status')).toContainText('2 models from your key')
  await page.getByTestId('ai-models-refresh').click()
  await expect(menu.locator('option')).toHaveText(['gemini-flash-latest', 'gemini-9-ultra', 'gemini-2.5-pro', 'Other (type a name)…'])
  await menu.selectOption('gemini-2.5-pro')
  await menu.selectOption('__other')
  await page.getByTestId('ai-settings-model-typed').fill('gemini-custom-tuned')
  await page.getByTestId('ai-settings-model-typed').press('Enter')
  await expect(menu).toHaveValue('gemini-custom-tuned')
  await page.getByRole('button', { name: 'Done' }).click()
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('mykeep-ai-key-v1')!).model)).toBe('gemini-custom-tuned')
})

test('a reply that did not finish says why and offers Retry, which sends the request again', async ({ page }) => {
  await fresh(page)
  const sent = await mockGemini(page, [text(''), text('This week felt calm.')])
  await addKey(page)
  await page.getByTestId('ai-input').fill('Reflect on my week')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-reply')).toContainText('empty answer')
  await page.getByTestId('ai-retry').click()
  await expect(page.getByTestId('ai-reply').last()).toContainText('This week felt calm.')
  expect(JSON.stringify(sent.at(-1).contents)).toContain('Reflect on my week')
  // The unfinished turn isn't kept in the conversation.
  expect(sent.at(-1).contents.length).toBe(1)
})

test('suggest a reorganisation: overview, a plan with a tick per step, only ticked steps run, undo', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Paris ideas', 'Louvre on Monday')
  await newTextNote(page, 'Paris food', 'Try the crêpes')
  let round = 0
  let ids: string[] = []
  let planResult: any = null
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') { await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } }); return }
    const body = req.postDataJSON()
    const last = () => body.contents.flatMap((c: any) => c.parts).filter((p: any) => p.functionResponse).pop().functionResponse.response
    round++
    if (round === 1) { await route.fulfill({ json: fn('organize_overview', {}) }); return }
    if (round === 2) {
      ids = last().result.untagged.notes.map((n: any) => n.id)
      await route.fulfill({ json: fn('plan_steps', { steps: [{ step: 'Tag the 2 Paris notes with Travel/France', doable: true }, { step: 'Make a tag Someday', doable: true }] }) })
      return
    }
    if (round === 3) { planResult = last().result; await route.fulfill({ json: fn('tag_notes', { ids, add: ['Travel/France'] }) }); return }
    await route.fulfill({ json: text('Tagged your Paris notes. I left out the Someday tag as you asked.') })
  })
  await addKey(page)
  await page.getByTestId('ai-input').fill('Suggest a reorganisation of my notes and tags')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-plan-step')).toHaveCount(2)
  await expect(page.getByTestId('ai-approve')).toHaveText('Run all steps')
  await page.getByTestId('ai-plan-step').nth(1).uncheck()
  await expect(page.getByTestId('ai-approve')).toHaveText('Run 1 step')
  await page.getByTestId('ai-approve').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Tagged Travel/France on 2 notes')
  expect(planResult.do_now).toEqual(['Tag the 2 Paris notes with Travel/France'])
  expect(planResult.user_unticked).toEqual(['Make a tag Someday'])
  await settle(page)
  await page.getByTestId('ai-undo').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Undone')
})

test('regression: "show me all notes that have doctors phone numbers" shows those notes', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Dr. Mehta', 'Cardiologist, call 98200 12345')
  await newTextNote(page, 'Plumber', '555-123-4567')
  let round = 0
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') { await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } }); return }
    const body = req.postDataJSON()
    round++
    if (round === 1) { await route.fulfill({ json: fn('search_notes', { query: 'doctor OR dr OR physician OR clinic', has_phone: true }) }); return }
    if (round === 2) {
      const found = body.contents.flatMap((c: any) => c.parts).filter((p: any) => p.functionResponse).pop().functionResponse.response.result
      await route.fulfill({ json: fn('show_notes', { ids: found.notes.map((n: any) => n.id) }) })
      return
    }
    await route.fulfill({ json: text('Here is the note with your doctor\'s number.') })
  })
  await addKey(page)
  await page.getByTestId('ai-input').fill('show me all notes that have doctors phone numbers')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-reply')).toContainText("doctor's number")
  await expect(page.getByTestId('ai-source')).toHaveCount(1)
  await expect(page.getByTestId('ai-source')).toContainText('Dr. Mehta')
  await expect(page.getByTestId('ai-retry')).toHaveCount(0)
})

test('Deeper insights dynamic content: zero clipping/overflow, automatic vertical & horizontal scrolling', async ({ page }) => {
  await fresh(page)
  const manyFacts = Array.from({ length: 10 }, (_, i) => ({
    label: `Detailed Specification Metric Label Number ${i + 1}`,
    value: `Concrete measured value ${i + 1} with extra specification details and model code KB216-REV-${i + 1}`,
  }))
  const manyLinks = Array.from({ length: 6 }, (_, i) => ({
    title: `Official Support Manual and Driver Download Page ${i + 1}`,
    url: `https://support.dell.com/documentation/very/long/unbroken/path/segment/number/${i + 1}/manual.pdf`,
    why: `Official documentation resource ${i + 1}`,
  }))
  const manySources = Array.from({ length: 12 }, (_, i) => ({
    web: { uri: `https://support.dell.com/source/${i + 1}`, title: `Official Dell Support Reference Document Number ${i + 1} — support.dell.com` },
  }))
  const answer = {
    summary: 'Comprehensive research summary for a note with dense dynamic facts, long unbroken links, many sources, and long masked preview text.',
    kind: 'product',
    facts: manyFacts,
    links: manyLinks,
    suggestions: [
      { text: 'Set a warranty expiry reminder before the coverage window ends', type: 'reminder', at: '2099-11-15T09:00' },
      { text: 'Download the latest keyboard firmware and user manual', type: 'todo', value: 'Download firmware' },
      { text: 'File under Hardware/Peripherals', type: 'tag', value: 'Hardware/Peripherals' },
    ],
    related: [],
    tags: ['HardwarePeripherals', 'WorkstationAccessories', 'OfficeSetup2026'],
    dates: [{ what: 'Extended manufacturer warranty deadline', at: '2099-12-01T09:00' }],
    todos: ['Register serial number online', 'Save receipt PDF copy'],
  }
  await mockGemini(page, [{ candidates: [{
    content: { parts: [{ text: '```json\n' + JSON.stringify(answer) + '\n```' }] },
    groundingMetadata: { webSearchQueries: ['Dell KB216 specs', 'Dell KB216 manual'], groundingChunks: manySources },
  }] }])
  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Dell KB216 Keyboard', ('Specs and receipt note line. Call +91 98765 43210.\n').repeat(18))
  await card(page, 'Dell KB216').click()
  await page.getByTestId('note-insights').locator('summary').click()
  await page.getByTestId('deep-mask-toggle').check()
  await page.getByTestId('deep-insights-run').click()
  await expect(page.getByTestId('deep-facts')).toContainText('KB216-REV-10')

  // Expand both dynamic collapsible lists (12 sources + long "What was sent" preview).
  await page.getByTestId('deep-sources').locator('summary').click()
  await page.getByTestId('deep-sent').locator('summary').click()
  await settle(page)

  // Verify zero horizontal page overflow, zero off-screen controls, zero clipped buttons, zero overlaps.
  await checkLayout(page, 'deep-insights-dense')

  // Verify automatic vertical scrolling on editor and internal bounded scroll containers (sources & sent preview).
  const scrollInfo = await page.evaluate(() => {
    const editor = document.querySelector('.editor-scroll') as HTMLElement
    const sources = document.querySelector('.deep-sources') as HTMLElement
    const sent = document.querySelector('.deep-sent') as HTMLElement
    const tags = document.querySelector('[data-testid="deep-tags"]') as HTMLElement
    return {
      pageOverflowX: document.documentElement.scrollWidth > document.documentElement.clientWidth + 1,
      editorScrollableY: editor.scrollHeight > editor.clientHeight && /(auto|scroll)/.test(getComputedStyle(editor).overflowY),
      sourcesOverflowY: getComputedStyle(sources).overflowY,
      sourcesScrollableY: sources.scrollHeight > sources.clientHeight,
      sentOverflowY: getComputedStyle(sent).overflowY,
      sentScrollableY: sent.scrollHeight > sent.clientHeight,
      tagsOverflowX: getComputedStyle(tags).overflowX,
    }
  })
  expect(scrollInfo.pageOverflowX).toBe(false)
  expect(scrollInfo.editorScrollableY).toBe(true)
  expect(scrollInfo.sourcesOverflowY).toMatch(/auto|scroll/)
  expect(scrollInfo.sourcesScrollableY).toBe(true)
  expect(scrollInfo.sentOverflowY).toMatch(/auto|scroll/)
  expect(scrollInfo.sentScrollableY).toBe(true)
  expect(scrollInfo.tagsOverflowX).toMatch(/auto|scroll/)

  // Scrolling to the very bottom reaches the last dynamic button cleanly and keeps it visible in the viewport.
  const bottomBtn = page.getByTestId('deep-run-unmasked')
  await bottomBtn.scrollIntoViewIfNeeded()
  await expect(bottomBtn).toBeVisible()
  await checkLayout(page, 'deep-insights-dense-scrolled')
})

test('Deeper insights is surfaced in Insights summary and top-bar AI dialog, auto-expands and runs cleanly', async ({ page }) => {
  await fresh(page)
  const answer = {
    summary: 'Noise-cancelling headphones with 1-year standard warranty.',
    kind: 'Product',
    facts: [{ label: 'Warranty', value: '1 year limited' }],
    links: [], suggestions: [], related: [], tags: [], dates: [], todos: [],
  }
  const sent = await mockGemini(page, [text(JSON.stringify(answer))])
  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Sony WH-1000XM5', 'Check warranty and earpad replacement options')
  await card(page, 'Sony WH-1000XM5').click()

  // Collapsed summary cues Deeper insights when an AI key is configured.
  const summary = page.locator('[data-testid="note-insights"] > summary')
  await expect(summary).toContainText('Deeper insights')

  // Expanding Insights shows the active AI provider & model before running.
  await summary.click()
  await expect(page.getByTestId('deep-insights-model-info')).toContainText('Using Google Gemini · gemini-flash-latest')
  await summary.click()

  // Open top-bar ✨ AI dialog -> Deeper insights card is right at the top.
  await page.getByTestId('editor-ai').click()
  const deepBtn = page.getByTestId('ai-dialog-deep-insights')
  await expect(deepBtn).toBeVisible()
  await checkLayout(page, 'ai-dialog-with-deep-insights')

  // Clicking it closes the dialog, expands Insights, and runs Deeper insights once.
  await deepBtn.click()
  await expect(page.getByTestId('ai-note-dialog')).toHaveCount(0)
  await expect(page.getByTestId('deep-insights-result')).toContainText('1 year limited')
  expect(sent.length).toBe(1)
  await checkLayout(page, 'deep-insights-from-ai-dialog')

  // Collapsing and re-expanding Insights keeps the cached result and does not fire another API call.
  await summary.click()
  await expect(page.getByTestId('deep-insights')).toHaveCount(0)
  await summary.click()
  await expect(page.getByTestId('deep-insights-result')).toContainText('1 year limited')
  expect(sent.length).toBe(1)
})
