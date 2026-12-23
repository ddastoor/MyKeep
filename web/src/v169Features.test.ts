import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import {
  clampNoteFontScale,
  clampNoteFontWeight,
  noteFontScaleLabel,
  noteFontWeightLabel,
} from './store'
import { findInNoteFields, findMatches, renderedMarkdownTexts } from './domain/editing'
import {
  buildDeepInput,
  buildDeepPrompt,
  buildFollowUpInput,
  buildFollowUpPrompt,
  clearAllThreads,
  clearThread,
  deduplicateDeepResult,
  fetchSuggestedImages,
  getIncludeWebImages,
  hasSeenHistory,
  loadSeenHistory,
  normalizeSeenKey,
  normalizeUrlKey,
  parseDeep,
  prepareInput,
  recordSeenHistory,
  resetSeenHistory,
  runDeepInsights,
  setDeepImageFetcherForTests,
  setIncludeWebImages,
  type DeepInsights,
  type DeepSeenHistory,
} from './ai/deepInsights'
import { setFetchForTests, type AiConfig } from './ai/providers'
import { newChecklistItem, newNote } from './model'
import type { WebImageResult } from './domain/webImages'

describe('v1.69.0 features: typography, in-note search, Deeper Insights web images & duplicate-free history', () => {
  beforeEach(() => {
    clearAllThreads()
    setIncludeWebImages(false)
    setDeepImageFetcherForTests(null)
    setFetchForTests(fetch)
  })
  afterEach(() => {
    clearAllThreads()
    setIncludeWebImages(false)
    setDeepImageFetcherForTests(null)
    setFetchForTests(fetch)
  })

  it('clamps and snaps note font scale & boldness consistently with Android', () => {
    expect(clampNoteFontScale(0.2)).toBe(0.8)
    expect(clampNoteFontScale(3.5)).toBe(1.6)
    expect(clampNoteFontScale(Number.NaN)).toBe(1)
    expect(clampNoteFontScale(1.14)).toBe(1.15)
    expect(noteFontScaleLabel(1.14)).toBe('115%')

    expect(clampNoteFontWeight(100)).toBe(400)
    expect(clampNoteFontWeight(950)).toBe(700)
    expect(clampNoteFontWeight(480)).toBe(500)
    expect(clampNoteFontWeight(590)).toBe(600)
    expect(noteFontWeightLabel(400)).toBe('Normal')
    expect(noteFontWeightLabel(500)).toBe('Medium')
    expect(noteFontWeightLabel(600)).toBe('Semi-bold')
    expect(noteFontWeightLabel(700)).toBe('Bold')
  })

  it('locates in-note matches across Title, Markdown Body, and Checklists with edge cases', () => {
    const hits = findInNoteFields(
      'Goa [trip] plan',
      'Hotel [trip] costs ₹5000. Trip is fun; triple check!',
      [{ id: 'c1', text: 'Book [trip] tickets' }, { id: 'c2', text: 'Pack sunglasses' }],
      '[trip]',
    )
    expect(hits.map((h) => h.section)).toEqual(['title', 'body', 'checklist'])
    expect(hits[2].itemId).toBe('c1')

    expect(findMatches('Trip planning; triple check; trip', 'trip', { wholeWord: true })).toHaveLength(2)
    expect(findMatches('Trip planning; trip', 'Trip', { caseSensitive: true })).toHaveLength(1)

    const rendered = renderedMarkdownTexts('## **Goa** Trip\n\n- [ ] Pack **sunscreen**\n\n---\n\n| Item | Cost |\n| --- | --- |\n| Hotel | ₹5000 |')
    expect(rendered).toContain('Goa Trip')
    expect(rendered).toContain('Pack sunscreen')
    expect(rendered).toContain('₹5000')
  })

  it('persists Include web images pref, parses image_queries, and fetches/deduplicates safely', async () => {
    expect(getIncludeWebImages()).toBe(false)
    setIncludeWebImages(true)
    expect(getIncludeWebImages()).toBe(true)

    expect(buildDeepPrompt([], Date.now(), true)).toContain('"image_queries"')
    expect(buildDeepPrompt([], Date.now(), false)).not.toContain('"image_queries"')
    expect(buildFollowUpPrompt([], true, Date.now(), true)).toContain('"image_queries"')

    const parsed = parseDeep('```json\n{"summary":"Test","image_queries":["Sony XM5","Sony XM5","Bose Ultra","Sennheiser M4","Fourth ignored"]}\n```', [])
    expect(parsed?.imageQueries).toEqual(['Sony XM5', 'Bose Ultra', 'Sennheiser M4'])

    let usedEngine = ''
    const makeImg = (n: number): WebImageResult => ({
      id: `i${n}`, title: `Img ${n}`, imageUrl: `https://images.example.com/a${n}.jpg?utm_source=abc`,
      thumbnailUrl: `https://images.example.com/t${n}.jpg`, pageUrl: 'https://example.com', source: 'Openverse', attribution: 'Openverse',
      width: 800, height: 600, provider: 'openverse',
    })
    const fetcher = async (_q: string, engine: string) => {
      usedEngine = engine
      return [makeImg(1), makeImg(2), makeImg(1)]
    }

    const free = await fetchSuggestedImages(['Sony XM5'], 'product', '', new Set(['https://images.example.com/a1.jpg']), '', fetcher)
    expect(usedEngine).toBe('free')
    expect(free).toHaveLength(1)
    expect(free[0].id).toBe('i2')

    const google = await fetchSuggestedImages(['Sony XM5'], 'product', '', new Set(), 'serper-key', fetcher)
    expect(usedEngine).toBe('google')
    expect(google).toHaveLength(2)

    // Personal notes skip fallback image fetch
    const personal = await fetchSuggestedImages([], 'personal', 'Diary entry', new Set(), '', fetcher)
    expect(personal).toHaveLength(0)

    // Network errors degrade gracefully
    const failed = await fetchSuggestedImages(['Sony XM5'], 'product', '', new Set(), '', async () => { throw new Error('offline') })
    expect(failed).toHaveLength(0)
  })

  it('never repeats previously suggested items across Refresh & Clear until Reset history, and masks secrets in exclusion list', async () => {
    expect(normalizeUrlKey('https://www.Example.com/page/?utm_source=x&id=2#top')).toBe('example.com/page?id=2')
    expect(normalizeSeenKey('  • Buy Charger!!  ')).toBe('buy charger')

    const note = newNote({
      id: 'n-sony',
      title: 'Sony WH-1000XM5',
      body: 'Existing https://existing.example.com/manual and [[Existing Note]]\n- [ ] Already listed task',
      checklist: [newChecklistItem('Buy travel case')],
    })
    const other = newNote({ id: 'n-bose', title: 'Bose QC Ultra', body: 'Travel headphones' })

    const modelJson = JSON.stringify({
      summary: 'Sony WH-1000XM5 flagship ANC headphones.',
      kind: 'product',
      facts: [{ label: 'Battery', value: '30 hours with ANC' }],
      links: [
        { title: 'Sony Support', url: 'https://www.sony.com/xm5/?utm_source=web', why: 'official' },
        { title: 'Existing', url: 'https://existing.example.com/manual/', why: 'in note' },
      ],
      suggestions: [
        { text: 'Update firmware via Sound Connect', type: 'tip', value: null, at: null, id: null },
        { text: 'Buy travel case', type: 'todo', value: 'Buy travel case', at: null, id: null },
      ],
      related: [{ id: 'n1', why: 'headphones comparison' }],
      tags: ['Audio', 'Headphones'],
      dates: [{ what: 'Warranty check', at: '2027-06-01T09:00' }],
      todos: ['Already listed task', 'Register warranty'],
      follow_ups: ['Compare Sony XM5 vs Bose QC Ultra'],
      image_queries: ['Sony WH-1000XM5 black'],
    })

    const sentBodies: string[] = []
    setFetchForTests(async (_url, init) => {
      sentBodies.push(String(init?.body ?? ''))
      return new Response(JSON.stringify({
        candidates: [{
          content: { parts: [{ text: '```json\n' + modelJson + '\n```' }] },
          groundingMetadata: {
            groundingChunks: [
              { web: { uri: 'https://www.sony.com/xm5/', title: 'sony.com' } },
              { web: { uri: 'https://existing.example.com/manual', title: 'existing.example.com' } },
            ],
          },
        }],
      }), { status: 200, headers: { 'content-type': 'application/json' } })
    })
    setDeepImageFetcherForTests(async () => [{
      id: 'i1', title: 'Sony XM5', imageUrl: 'https://img.example/xm5.jpg', thumbnailUrl: 'https://img.example/xm5-t.jpg',
      pageUrl: 'https://img.example', source: 'Openverse', attribution: 'Openverse', width: 800, height: 600, provider: 'openverse',
    }])

    const cfg: AiConfig = { provider: 'gemini', apiKey: 'AIzaTestKey', model: 'gemini-2.5-flash' }
    const pass1 = await runDeepInsights(cfg, note, [note, other], [], ['Audio'], ['Audio', 'Headphones'], { mask: false, maskNames: false, includeImages: true })
    expect(pass1.allFilteredAsSeen).toBe(false)
    expect(pass1.facts).toHaveLength(1)
    expect(pass1.links).toHaveLength(1) // existing.example.com filtered out
    expect(pass1.suggestions).toHaveLength(1) // "Buy travel case" already in checklist filtered out
    expect(pass1.tags).toEqual(['Headphones']) // "Audio" already on note filtered out
    expect(pass1.todos).toEqual(['Register warranty']) // "Already listed task" filtered out
    expect(pass1.suggestedImages).toHaveLength(1)

    recordSeenHistory(note.id, pass1)
    expect(hasSeenHistory(note.id)).toBe(true)

    // Clear thread preserves seen history!
    clearThread(note.id)
    expect(hasSeenHistory(note.id)).toBe(true)

    // Pass 2 sends PREVIOUSLY SUGGESTED & filters all repeated items cleanly
    const pass2 = await runDeepInsights(cfg, note, [note, other], [], ['Audio'], ['Audio', 'Headphones'], { mask: false, maskNames: false, includeImages: true })
    expect(sentBodies[sentBodies.length - 1]).toContain('PREVIOUSLY SUGGESTED')
    expect(pass2.allFilteredAsSeen).toBe(true)
    expect(pass2.facts).toHaveLength(0)
    expect(pass2.links).toHaveLength(0)
    expect(pass2.suggestions).toHaveLength(0)
    expect(pass2.related).toHaveLength(0)
    expect(pass2.tags).toHaveLength(0)
    expect(pass2.dates).toHaveLength(0)
    expect(pass2.todos).toHaveLength(0)
    expect(pass2.followUps).toHaveLength(0)
    expect(pass2.suggestedImages).toHaveLength(0)

    // Reset history restores fresh pass!
    resetSeenHistory(note.id)
    expect(hasSeenHistory(note.id)).toBe(false)
    expect(loadSeenHistory(note.id).facts).toHaveLength(0)
    const pass3 = await runDeepInsights(cfg, note, [note, other], [], ['Audio'], ['Audio', 'Headphones'], { mask: false, maskNames: false, includeImages: true })
    expect(pass3.allFilteredAsSeen).toBe(false)
    expect(pass3.facts).toHaveLength(1)
    expect(pass3.suggestedImages).toHaveLength(1)

    // Exclusion list is also injected in follow-up inputs and masked when mask=true
    const secretSeen: DeepSeenHistory = {
      noteId: note.id, updatedAt: Date.now(),
      facts: ['Support phone: +1 555-867-5309'], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [], followUps: [], imageUrls: [], imageQueries: [],
    }
    expect(buildDeepInput('note', [], secretSeen)).toContain('PREVIOUSLY SUGGESTED')
    expect(buildFollowUpInput('note', [], [], 'More?', secretSeen)).toContain('PREVIOUSLY SUGGESTED')
    const maskedPrep = prepareInput(note, [note], [], [], { mask: true, maskNames: false, seen: secretSeen })
    expect(maskedPrep.input).not.toContain('555-867-5309')
    expect(maskedPrep.input).toContain('[phone 1]')

    // Pure deduplicateDeepResult check on empty raw result doesn't falsely set allFilteredAsSeen
    const emptyRes: DeepInsights = {
      summary: 'Nothing new', kind: null, facts: [], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [], followUps: [],
      sources: [], queries: [], searchWidget: null, sent: '', masked: [], model: null,
    }
    expect(deduplicateDeepResult(emptyRes, note, [], [], secretSeen).allFilteredAsSeen).toBe(false)
  })
})
