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
