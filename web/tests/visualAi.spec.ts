import { expect, test, type Page } from '@playwright/test'
import { card, fresh, newTextNote, shot } from './helpers'

// The AI screens in the visual tour: setup, chat, prompt library, the ✨ note sheet and AI tools,
// on every screen size, with the same layout checks as the main tour.

async function mockGemini(page: Page) {
  await page.route('https://generativelanguage.googleapis.com/**', async (route) => {
    const req = route.request()
    if (req.method() === 'GET') {
      await route.fulfill({ json: { models: [{ name: 'models/gemini-flash-latest', supportedGenerationMethods: ['generateContent'] }] } })
      return
    }
    const body = JSON.stringify(req.postDataJSON())
    let parts: unknown[]
    if (body.includes('THIS NOTE') && body.includes('OTHER NOTES')) parts = [{ text: '```json\n' + JSON.stringify({
      summary: 'A thorough web-grounded summary for your trip note with official links and next steps.',
      kind: 'event',
      facts: [
        { label: 'Best season to visit', value: 'November to February with dry weather' },
        { label: 'Official airline check-in window', value: 'Opens 48 hours before departure' },
        { label: 'Typical airport transfer duration', value: '45 to 60 minutes depending on coastal traffic' },
      ],
      links: [
        { title: 'Official Goa Tourism Travel Planning Guide', url: 'https://goa-tourism.com/planning/very/long/path/without/spaces/to/verify/wrapping', why: 'Official visitor information' },
      ],
      suggestions: [
        { text: 'Check in online 48 hours before departure', type: 'todo', value: 'Check in online' },
        { text: 'Tag this note under Travel', type: 'tag', value: 'Travel' },
      ],
      related: [],
      tags: ['Travel', 'GoaTrip', 'BeachVacation2026'],
      dates: [{ what: 'Flight departure', at: '2099-03-12T09:00' }],
      todos: ['Confirm airport pickup'],
    }) + '\n```' }]
    else if (body.includes('functionResponse')) parts = [{ text: 'Made your packing list for the beach. I added sunscreen and a towel, and tagged it **Travel**.' }]
    else if (body.includes('weekly digest')) parts = [{ text: JSON.stringify({ title: 'Weekly digest · this week', text: '## This week\n- Booked the plumber\n- Car service on Friday', items: null }) }]
    else if (body.includes('"tools"')) parts = [{ functionCall: { name: 'create_note', args: { title: 'Beach packing', items: ['Towel', 'Sunscreen', 'Hat'], tags: ['Travel'] } } }]
    else parts = [{ text: '{"title":null,"text":"- Flights on Friday\\n- Hotel already booked","items":null,"tags":null,"reminders":null,"message":null}' }]
    await route.fulfill({ json: { candidates: [{
      content: { parts },
      ...(body.includes('THIS NOTE') ? { groundingMetadata: {
        webSearchQueries: ['Goa travel guide', 'Goa airport transfer time'],
        groundingChunks: [
          { web: { uri: 'https://goa-tourism.com/1', title: 'goa-tourism.com' } },
          { web: { uri: 'https://goa-tourism.com/2', title: 'Official Goa Tourism Guide' } },
        ],
      } } : {}),
    }] } })
  })
}

test('AI visual tour @visual', async ({ page }, info) => {
  await fresh(page)
  await mockGemini(page)
  await page.goto('./#/ai')
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await shot(page, info, '60_ai_setup')
  await page.getByTestId('ai-key').fill('AIzaTestKey1234567890')
  await page.getByTestId('ai-test').click()
  await expect(page.getByTestId('ai-test-result')).toContainText('The key works')
  await page.getByTestId('ai-new-password').fill('secret123')
  await page.getByTestId('ai-new-password2').fill('secret123')
  await page.getByTestId('ai-save').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()
  await shot(page, info, '61_ai_chat_empty')

  await page.getByTestId('ai-input').fill('Make a packing list for the beach')
  await page.getByTestId('ai-send').click()
  await expect(page.getByTestId('ai-reply')).toContainText('Made your packing list')
  await shot(page, info, '62_ai_chat_reply')

  await page.getByTestId('ai-presets').click()
  await shot(page, info, '63_ai_presets')
  await page.getByTestId('ai-presets-edit').click()
  await expect(page.getByTestId('prompt-library-editor')).toBeVisible()
  await shot(page, info, '64_prompt_library_editor')
  await page.keyboard.press('Escape')
  await page.keyboard.press('Escape')

  await page.getByTestId('ai-tools').click()
  await shot(page, info, '65_ai_tools')
  await page.getByTestId('ai-tool-digest').click()
  await expect(page.getByTestId('ai-tool-result')).toContainText('Car service')
  await shot(page, info, '66_ai_tool_result')
  await page.keyboard.press('Escape')

  await page.goto('./#/notes')
  await newTextNote(page, 'Trip', 'We fly on Friday and the hotel is booked already, yay.')
  await card(page, 'Trip').click()
  await page.getByTestId('editor-ai').click()
  await expect(page.getByTestId('ai-note-dialog')).toBeVisible()
  await shot(page, info, '67_ai_note_sheet')
  await page.getByTestId('ai-preset-summarize').click()
  await expect(page.getByTestId('ai-note-result')).toContainText('Hotel already booked')
  await shot(page, info, '68_ai_note_result')
  await page.keyboard.press('Escape')

  await page.getByTestId('note-insights').locator('summary').click()
  await page.getByTestId('deep-insights-run').click()
  await expect(page.getByTestId('deep-summary')).toContainText('web-grounded summary')
  await shot(page, info, '69_deep_insights_result')
})
