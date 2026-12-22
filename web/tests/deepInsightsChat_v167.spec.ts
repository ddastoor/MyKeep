import { expect, test, type Page } from '@playwright/test'
import { card, checkLayout, fresh, newTextNote, settle, shot } from './helpers'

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

async function addKey(page: Page) {
  await page.goto('./#/ai')
  await expect(page.getByTestId('ai-setup')).toBeVisible()
  await page.getByTestId('ai-key').fill('AIzaTestKey1234567890')
  await page.getByTestId('ai-test').click()
  await expect(page.getByTestId('ai-test-result')).toContainText('The key works')
  await page.getByTestId('ai-new-password').fill('secret123')
  await page.getByTestId('ai-new-password2').fill('secret123')
  await page.getByTestId('ai-save').click()
  await expect(page.getByTestId('ai-chat')).toBeVisible()
}

test('Conversational Deeper Insights: initial research -> follow-up chip -> live note context -> Web search off -> Expand modal -> persistence @visual', async ({ page }, info) => {
  await fresh(page)

  const turn1 = {
    summary: 'Sony WH-1000XM5 wireless ANC headphones with 30-hour battery life and multipoint Bluetooth.',
    kind: 'product',
    facts: [
      { label: 'Battery life', value: 'Up to 30 hours with ANC on' },
      { label: 'Charging', value: '3 min USB-PD charge gives 3 hours playback' },
    ],
    links: [{ title: 'Sony WH-1000XM5 Support', url: 'https://www.sony.com/electronics/support/wh-1000xm5', why: 'manuals & firmware' }],
    suggestions: [
      { text: 'Check firmware version in Sony Sound Connect app', type: 'tip' },
      { text: 'Compare earpad replacement options', type: 'todo', value: 'Check Sony XM5 earpad replacement price' },
    ],
    related: [],
    tags: ['Audio'],
    dates: [],
    todos: ['Register serial number for warranty'],
    follow_ups: ['Compare WH-1000XM5 vs Bose QC Ultra', 'What is the typical India price?'],
  }

  const turn2 = {
    summary: 'WH-1000XM5 is lighter (250g) with better call mics; Bose QC Ultra folds flat and offers slightly stronger low-frequency ANC.',
    kind: 'product',
    facts: [
      { label: 'Weight', value: 'Sony 250g vs Bose QC Ultra 254g' },
      { label: 'Foldability', value: 'Bose folds flat; Sony uses a larger flat case' },
    ],
    links: [{ title: 'Sony vs Bose Spec Sheet', url: 'https://www.rtings.com/headphones/tools/compare', why: 'lab comparison' }],
    suggestions: [{ text: 'Try both in-store for clamping comfort before buying', type: 'tip' }],
    related: [],
    tags: [],
    dates: [],
    todos: ['Test mic clarity on a call'],
    follow_ups: ['Turn this into a pros and cons checklist'],
  }

  const turn3 = {
    summary: 'Here is a crisp pros-and-cons checklist built directly from your note without web search.',
    kind: 'product',
    facts: [{ label: 'Best pick for calls', value: 'Sony WH-1000XM5 (8-mic beamforming)' }],
    links: [{ title: 'Dropped link', url: 'https://invented.example/ignored', why: 'should be filtered' }],
    suggestions: [{ text: 'Decide based on travel case size vs call quality', type: 'tip' }],
    related: [],
    tags: [],
    dates: [],
    todos: ['Confirm USB-C PD charger in travel pouch'],
    follow_ups: ['Draft a quick buying decision summary'],
  }

  const turn4 = {
    summary: 'Go with Sony WH-1000XM5 if work calls and 30h battery matter most; choose Bose QC Ultra if compact folding travel size wins.',
    kind: 'product',
    facts: [],
    links: [],
    suggestions: [],
    related: [],
    tags: [],
    dates: [],
    todos: [],
    follow_ups: [],
  }

  const sent = await mockGemini(page, [
    {
      candidates: [{
        content: { parts: [{ text: '```json\n' + JSON.stringify(turn1) + '\n```' }] },
        groundingMetadata: {
          webSearchQueries: ['Sony WH-1000XM5 specs'],
          groundingChunks: [{ web: { uri: 'https://vertexaisearch.cloud.google.com/grounding-api-redirect/sony', title: 'sony.com' } }],
        },
      }],
    },
    {
      candidates: [{
        content: { parts: [{ text: '```json\n' + JSON.stringify(turn2) + '\n```' }] },
        groundingMetadata: {
          webSearchQueries: ['Sony WH-1000XM5 vs Bose QC Ultra'],
          groundingChunks: [{ web: { uri: 'https://vertexaisearch.cloud.google.com/grounding-api-redirect/rtings', title: 'rtings.com' } }],
        },
      }],
    },
    {
      candidates: [{ content: { parts: [{ text: '```json\n' + JSON.stringify(turn3) + '\n```' }] } }],
    },
    {
      candidates: [{ content: { parts: [{ text: '```json\n' + JSON.stringify(turn4) + '\n```' }] } }],
    },
  ])

  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Sony WH-1000XM5', 'Considering buying Sony WH-1000XM5 for flights and daily work calls.')
  await card(page, 'Sony WH-1000XM5').click()
  await page.getByTestId('note-insights').locator('summary').click()

  // Fresh state shows BOTH the one-tap Deeper insights button AND the direct follow-up composer!
  await expect(page.getByTestId('deep-insights-run')).toBeVisible()
  await expect(page.getByTestId('deep-followup-input')).toBeVisible()
  await expect(page.getByTestId('deep-web-toggle')).toContainText('Web search: On')

  // Turn 1: tap Deeper insights -> structured report + follow-up chips appear.
  await page.getByTestId('deep-insights-run').click()
  await expect(page.getByTestId('deep-summary')).toContainText('30-hour battery life')
  await expect(page.getByTestId('deep-followup-chip-0')).toContainText('Compare WH-1000XM5 vs Bose QC Ultra')

  // Add Turn 1 answer AND Turn 1 facts to the note — verify the note updates immediately!
  await page.getByTestId('deep-add-answer').click()
  await page.getByTestId('deep-add-all').click()
  await expect(page.getByTestId('deep-facts')).toContainText('Done')

  // Turn 2: tap follow-up chip -> request automatically sends the UPDATED note body + Turn 1 summary!
  await page.getByTestId('deep-followup-chip-0').click()
  await expect(page.getByTestId('deep-turn-question-1')).toContainText('Compare WH-1000XM5 vs Bose QC Ultra')
  await expect(page.getByTestId('deep-turn-answer-1')).toContainText('WH-1000XM5 is lighter (250g)')
  expect(sent).toHaveLength(2)
  expect(sent[1].tools).toEqual([{ google_search: {} }])
  expect(JSON.stringify(sent[1])).toContain('Up to 30 hours with ANC on')
  expect(JSON.stringify(sent[1])).toContain('PREVIOUS INSIGHTS & CONVERSATION')

  // Add Turn 2 answer and Turn 2 to-dos to the note.
  await page.getByTestId('deep-turn-add-answer-1').click()
  await page.getByTestId('deep-turn-todos-add-1').click()
  await expect(page.getByTestId('deep-turn-todos-1')).toContainText('Added.')

  await checkLayout(page, 'deep_insights_chat_inline')
  await shot(page, info, 'deep_insights_chat_inline')

  // Turn 3: toggle Web search OFF -> type custom question -> verify google_search tool is NOT sent and "Note only" renders!
  await page.getByTestId('deep-web-toggle').click()
  await expect(page.getByTestId('deep-web-toggle')).toContainText('Web search: Off')
  await page.getByTestId('deep-followup-input').fill('Turn this into a quick pros and cons list')
  await page.getByTestId('deep-followup-send').click()
  await expect(page.getByTestId('deep-turn-question-2')).toContainText('Note only')
  await expect(page.getByTestId('deep-turn-answer-2')).toContainText('without web search')
  await expect(page.getByTestId('deep-turn-links-2')).toHaveCount(0)
  expect(sent).toHaveLength(3)
  expect(sent[2].tools).toBeUndefined()

  // Expand modal: shows all 3 turns, lets user ask Turn 4 inside modal, and syncs back inline!
  await page.getByTestId('deep-expand').click()
  const modal = page.getByTestId('deep-expanded-dialog')
  await expect(modal).toBeVisible()
  await expect(modal.getByTestId('exp-deep-turn-2')).toBeVisible()
  await modal.getByTestId('exp-deep-followup-input').fill('Give me a one-line buying verdict')
  await modal.getByTestId('exp-deep-followup-send').click()
  await expect(modal.getByTestId('exp-deep-turn-answer-3')).toContainText('Go with Sony WH-1000XM5')
  await checkLayout(page, 'deep_insights_chat_expanded')
  await shot(page, info, 'deep_insights_chat_expanded')

  await modal.getByRole('button', { name: 'Done' }).click()
  await expect(modal).toHaveCount(0)
  await expect(page.getByTestId('deep-turn-answer-3')).toContainText('Go with Sony WH-1000XM5')

  // Close and reopen note -> persisted 4-turn thread AND Done states remain intact!
  await settle(page)
  await page.getByTestId('editor-back').click()
  await expect(card(page, 'Sony WH-1000XM5')).toContainText('WH-1000XM5 is lighter (250g)')
  await expect(card(page, 'Sony WH-1000XM5')).toContainText('Test mic clarity on a call')

  await card(page, 'Sony WH-1000XM5').click()
  await page.getByTestId('note-insights').locator('summary').click()
  await expect(page.getByTestId('deep-turn-answer-3')).toContainText('Go with Sony WH-1000XM5')
  await expect(page.getByTestId('deep-facts')).toContainText('Done')

  // Clear resets back to fresh state cleanly.
  await page.getByTestId('deep-thread-clear').click()
  await expect(page.getByTestId('deep-insights-run')).toBeVisible()
})

test('Conversational Deeper Insights: start directly with a custom question without running initial report first', async ({ page }) => {
  await fresh(page)
  const sent = await mockGemini(page, [
    {
      candidates: [{
        content: {
          parts: [{
            text: JSON.stringify({
              summary: 'For 4 people, double the rice to 2 cups and simmer covered for 18 minutes.',
              kind: 'recipe',
              facts: [{ label: 'Rice for 4', value: '2 cups basmati (rinsed)' }],
              links: [],
              suggestions: [{ text: 'Soak basmati for 20 minutes first', type: 'tip' }],
              related: [], tags: ['Cooking'], dates: [], todos: [],
              follow_ups: ['What side dish pairs best?'],
            }),
          }],
        },
      }],
    },
  ])
  await addKey(page)
  await page.goto('./#/notes')
  await newTextNote(page, 'Jeera Rice', '1 cup basmati rice, 1 tsp cumin seeds, ghee, 2 cups water.')
  await card(page, 'Jeera Rice').click()
  await page.getByTestId('note-insights').locator('summary').click()

  // Turn off web search and ask directly from the fresh composer!
  await page.getByTestId('deep-web-toggle').click()
  await page.getByTestId('deep-followup-input').fill('Scale this recipe for 4 people')
  await page.getByTestId('deep-followup-send').click()

  await expect(page.getByTestId('deep-turn-question-0')).toContainText('Scale this recipe for 4 people')
  await expect(page.getByTestId('deep-summary')).toContainText('double the rice to 2 cups')
  expect(sent).toHaveLength(1)
  expect(sent[0].tools).toBeUndefined()

  // Tap tip suggestion's new one-tap "Add to note" button!
  await page.getByTestId('deep-suggestions').getByRole('button', { name: 'Add to note' }).click()
  await expect(page.getByTestId('deep-suggestions')).toContainText('Done')
  await settle(page)
  await page.getByTestId('editor-back').click()
  await expect(card(page, 'Jeera Rice')).toContainText('Soak basmati for 20 minutes first')
})
