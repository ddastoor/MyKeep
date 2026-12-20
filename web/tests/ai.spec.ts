import { expect, test, type Page } from '@playwright/test'
import { card, fresh, newTextNote, settle } from './helpers'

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

test('✨ Deeper insights in a note: unlocks, then shows related-in-meaning notes, tags, dates and to-dos', async ({ page }) => {
  await fresh(page)
  await newTextNote(page, 'Beach packing', 'Sunscreen, towel, hat')
  await newTextNote(page, 'Goa trip', 'Flights on 12 March 2099. Pay the hotel deposit.')
  // Without a key the panel has no AI button.
  await card(page, 'Goa trip').click()
  await page.getByTestId('note-insights').locator('summary').click()
  await expect(page.getByTestId('related-notes').or(page.getByText('No similar notes found.'))).toBeVisible()
  await expect(page.getByTestId('deep-insights')).toHaveCount(0)
  await page.getByTestId('editor-back').click()

  const sent = await mockGemini(page, [text(JSON.stringify({
    summary: 'Plans for a beach trip to Goa in March.',
    related: [{ id: 'n1', why: 'packing for the same trip' }],
    tags: ['Travel'],
    dates: [{ what: 'Flights', at: '2099-03-12T09:00' }],
    todos: ['Pay the hotel deposit'],
  }))])
  await addKey(page)
  await page.getByTestId('ai-lock').click()
  await page.goto('./#/notes')
  await card(page, 'Goa trip').click()
  await page.getByTestId('note-insights').locator('summary').click()
  // Nothing is sent until the button is pressed; a locked key asks for the password first.
  await page.getByTestId('deep-insights-run').click()
  expect(sent).toHaveLength(0)
  await page.getByTestId('ai-password').fill('secret123')
  await page.getByTestId('ai-unlock-submit').click()
  await expect(page.getByTestId('deep-summary')).toHaveText('Plans for a beach trip to Goa in March.')
  await expect(page.getByTestId('deep-related')).toContainText('Beach packing')
  await expect(page.getByTestId('deep-related')).toContainText('packing for the same trip')
  expect(sent).toHaveLength(1)
  expect(JSON.stringify(sent[0])).toContain('n1 | Beach packing | Sunscreen, towel, hat')

  await page.getByTestId('deep-tags').getByRole('button', { name: 'Travel' }).click()
  await expect(page.getByTestId('deep-tags').getByRole('button', { name: 'Travel' })).toBeDisabled()
  await page.getByTestId('deep-set-reminder').click()
  await expect(page.getByTestId('deep-dates')).toContainText('Reminder set')
  await page.getByTestId('deep-todos-add').click()
  await expect(page.getByTestId('deep-todos')).toContainText('Added.')
  await settle(page)
  await page.getByTestId('editor-back').click()
  await expect(card(page, 'Goa trip')).toContainText('Pay the hotel deposit')

  // The note changed since, so the old answer is out of date and the button is offered again.
  await card(page, 'Goa trip').click()
  await page.getByTestId('note-insights').locator('summary').click()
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
