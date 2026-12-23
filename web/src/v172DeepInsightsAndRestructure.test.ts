import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import {
  clearAllThreads,
  deduplicateDeepResult,
  fetchSuggestedImages,
  imageCanonicalStem,
  runDeepInsights,
  setDeepImageFetcherForTests,
  type DeepInsights,
  type DeepSeenHistory,
} from './ai/deepInsights'
import {
  auditRestructurePreservation,
  buildRestructureFixInput,
  noteForPrompt,
  parseChecklistLine,
  presetById,
  RESTRUCTURE_STYLE_LABELS,
} from './ai/presets'
import { setFetchForTests, type AiConfig } from './ai/providers'
import { parseLocalTime } from './ai/tools'
import { matchesPickNotesQuery } from './ui/screens'
import { newChecklistItem, newNote } from './model'
import type { WebImageResult } from './domain/webImages'

describe('v1.72.0: Zero-duplicate Deeper Insights, Lossless Restructure Audit & Pick Notes multi-search', () => {
  beforeEach(() => {
    clearAllThreads()
    setDeepImageFetcherForTests(null)
    setFetchForTests(fetch)
  })
  afterEach(() => {
    clearAllThreads()
    setDeepImageFetcherForTests(null)
    setFetchForTests(fetch)
  })

  it('Part A: blocks reworded note facts, phones, codes, bullets, attachment captions & reminded dates while keeping net-new items', () => {
    const remindedMs = parseLocalTime('2027-06-01T09:00')!
    const note = newNote({
      id: 'n-basu',
      title: 'Basu Tailors',
      body: 'Shop 1, Sion East, Mumbai.\nPhone: +91 98201-12345\nAMFI Reg: ARN-364941\nBattery lasts 30 hours.\n- Call Basu before Friday',
      reminderTimeMillis: remindedMs,
      checklist: [newChecklistItem('Buy denim fabric')],
      attachments: [{
        id: 'att1', type: 'IMAGE', mimeType: 'image/jpeg', caption: 'Arvind (company)', transcript: '', durationMs: 0, createdAt: 1,
      }],
    })

    expect(noteForPrompt(note, ['Tailors'])).toContain('Reminder set:')

    const raw: DeepInsights = {
      summary: 'Bespoke denim tailor insights.',
      kind: 'place',
      facts: [
        { label: 'Location', value: 'Sion East, Mumbai' },
        { label: 'Contact', value: '98201-12345' },
        { label: 'Registration', value: 'ARN-364941' },
        { label: 'Battery life', value: 'Up to 30 hours with ANC' },
        { label: 'Driver', value: '30mm carbon fiber' },
        { label: 'Opening hours', value: '10 AM - 8 PM Tue-Sun' },
      ],
      links: [],
      suggestions: [
        { text: 'Visit Shop 1, Sion East, Mumbai', type: 'tip', value: null, at: null, noteId: null },
        { text: 'Remind me about fitting', type: 'reminder', value: null, at: '2027-06-01T09:05', noteId: null },
        { text: 'Ask about selvedge shrinkage allowance', type: 'tip', value: null, at: null, noteId: null },
      ],
      related: [],
      tags: [],
      dates: [
        { what: 'Existing fitting', at: '2027-06-01T09:05' },
        { what: 'Summer fabric sale', at: '2027-07-15T09:00' },
      ],
      todos: [
        'Call Basu before Friday',
        'Buy denim fabric',
        'Ask about selvedge fabric shrinkage',
      ],
      suggestedImages: [
        { id: 'im1', title: 'Arvind (company)', imageUrl: 'https://img.example/arvind.jpg', thumbnailUrl: 'https://img.example/arvind-t.jpg', pageUrl: 'https://example.com', source: 'Wikipedia', attribution: 'Wikipedia', width: 800, height: 600, provider: 'wikimedia' },
        { id: 'im2', title: 'Selvedge denim loom', imageUrl: 'https://img.example/loom.jpg', thumbnailUrl: 'https://img.example/loom-t.jpg', pageUrl: 'https://example.com', source: 'Wikimedia', attribution: 'Wikimedia', width: 800, height: 600, provider: 'wikimedia' },
      ],
      sources: [], queries: [], searchWidget: null, sent: '', masked: [], model: null,
    }

    const deduped = deduplicateDeepResult(raw, note, ['Tailors'], [note], null, false)
    expect(deduped.facts.map((f) => f.label)).toEqual(['Driver', 'Opening hours'])
    expect(deduped.suggestions.map((s) => s.text)).toEqual(['Ask about selvedge shrinkage allowance'])
    expect(deduped.dates.map((d) => d.what)).toEqual(['Summer fabric sale'])
    expect(deduped.todos).toEqual(['Ask about selvedge fabric shrinkage'])
    expect(deduped.suggestedImages?.map((i) => i.id)).toEqual(['im2'])
  })

  it('Part A: deduplicates Wikimedia filename stems, paginates images to page 2+, and executes 1-shot novelty retry on duplicate Refresh', async () => {
    expect(imageCanonicalStem('https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg')).toBe('arvind_store_mumbai')
    expect(imageCanonicalStem('https://thumb.wikimedia.org/wikipedia/commons/thumb/a/960px-Arvind_store_mumbai.jpg')).toBe('arvind_store_mumbai')
    expect(imageCanonicalStem('https://upload.wikimedia.org/wikipedia/commons/a/Arvind_store_mumbai.jpg')).toBe('arvind_store_mumbai')

    const pagesRequested: number[] = []
    const fetcher = async (_q: string, _eng: string, _key: string, page = 1): Promise<WebImageResult[]> => {
      pagesRequested.push(page)
      if (page === 1) {
        return [{
          id: 'p1', title: 'Arvind store', imageUrl: 'https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg',
          thumbnailUrl: 'https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg', pageUrl: 'https://en.wikipedia.org',
          source: 'Wikipedia', attribution: 'Wikipedia', width: 640, height: 480, provider: 'wikimedia',
        }]
      }
      if (page === 2) {
        return [
          {
            id: 'p2-dup', title: 'Arvind storefront', imageUrl: 'https://thumb.wikimedia.org/wikipedia/commons/thumb/a/960px-Arvind_store_mumbai.jpg',
            thumbnailUrl: 'https://thumb.wikimedia.org/wikipedia/commons/thumb/a/960px-Arvind_store_mumbai.jpg', pageUrl: 'https://en.wikipedia.org',
            source: 'Wikipedia', attribution: 'Wikipedia', width: 960, height: 720, provider: 'wikimedia',
          },
          {
            id: 'p2-fresh', title: 'Japanese selvedge loom', imageUrl: 'https://upload.wikimedia.org/wikipedia/commons/b/Selvedge_loom.jpg',
            thumbnailUrl: 'https://thumb.wikimedia.org/wikipedia/commons/thumb/b/640px-Selvedge_loom.jpg', pageUrl: 'https://en.wikipedia.org',
            source: 'Wikipedia', attribution: 'Wikipedia', width: 900, height: 600, provider: 'wikimedia',
          },
        ]
      }
      return []
    }

    const imgs = await fetchSuggestedImages(
      ['Arvind denim'], 'topic', '',
      new Set(['https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg']),
      '', fetcher,
      { seenImageStems: new Set(['arvind_store_mumbai']) },
    )
    expect(pagesRequested).toContain(2)
    expect(imgs.map((i) => i.id)).toEqual(['p2-fresh'])

    // 1-shot silent novelty retry
    const note = newNote({ id: 'n-retry', title: 'Sony WH-1000XM5', body: 'Wireless headphones' })
    const seen: DeepSeenHistory = {
      noteId: 'n-retry', updatedAt: Date.now(), rounds: 1, summaries: ['Overview of Sony WH-1000XM5 specs.'],
      facts: ['Battery: 30 hours with ANC'], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [], followUps: [],
      imageUrls: ['https://img.example/xm5-1.jpg'], imageStems: [], imageTitles: [], imageQueries: ['Sony XM5 side view'],
    }
    let calls = 0
    const sentBodies: string[] = []
    setFetchForTests(async (_url, init) => {
      calls++
      sentBodies.push(String(init?.body ?? ''))
      const payload = calls === 1
        ? { summary: 'Repeated', kind: 'product', facts: [{ label: 'Battery life', value: '30 hours with ANC' }] }
        : { summary: 'Alternatives and earpad care.', kind: 'product', facts: [{ label: 'Hinge care', value: 'Store flat in hardshell case' }] }
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: JSON.stringify(payload) }] } }] }), { status: 200 })
    })

    const cfg: AiConfig = { provider: 'gemini', apiKey: 'AIzaTestKey', model: 'gemini-2.5-flash' }
    const res = await runDeepInsights(cfg, note, [note], [], [], [], { mask: false, maskNames: false, includeImages: false, seen })
    expect(calls).toBe(2)
    expect(sentBodies[0]).toContain('FRESH-ANGLE DISCOVERY PASS')
    expect(sentBodies[1]).toContain('CRITICAL RETRY')
    expect(res.allFilteredAsSeen).toBe(false)
    expect(res.facts.map((f) => f.label)).toEqual(['Hinge care'])
  })

  it('Part B: audits lossless note restructuring across URLs, [[links]], emails, phones, codes, numbers & [x] items', () => {
    expect(presetById('restructure').needsInput).toBe('restructure')
    expect(RESTRUCTURE_STYLE_LABELS).toHaveLength(5)
    expect(parseChecklistLine('[x] Book flights')).toEqual({ text: 'Book flights', isChecked: true })
    expect(parseChecklistLine('[ ] Pack bags')).toEqual({ text: 'Pack bags', isChecked: false })

    const body = 'Contact Nitesh Patidar at nitesh@example.com or +91 98201-12345.\n' +
      'AMFI Reg ARN-364941, fee ₹5,000 due 12/03/2027.\n' +
      'See https://patidarfinancialfreedom.com/plan and [[Tax Planning 2027]].'
    const checklist = [{ text: 'Verify KYC documents', isChecked: true }, { text: 'Sign mandate', isChecked: false }]

    const lossy = {
      title: null, text: '## Advisor\nNitesh Patidar — email nitesh@example.com. Date: 12/03/2027.\n- [ ] Verify KYC documents\n- [ ] Sign mandate',
      items: null, tags: null, reminders: null, message: null,
    }
    const warn = auditRestructurePreservation(body, checklist, lossy)
    expect(warn.passed).toBe(false)
    expect(warn.missingItems.some((m) => m.includes('patidarfinancialfreedom.com'))).toBe(true)
    expect(warn.missingItems.some((m) => m.includes('[[Tax Planning 2027]]'))).toBe(true)
    expect(warn.missingItems.some((m) => m.includes('98201'))).toBe(true)
    expect(warn.missingItems.some((m) => m.includes('ARN-364941'))).toBe(true)
    expect(warn.missingItems.some((m) => m.includes('5,000'))).toBe(true)
    expect(warn.missingItems.some((m) => m.includes('Verify KYC documents'))).toBe(true)

    const fixInput = buildRestructureFixInput(body, lossy, warn.missingItems, 'Sections & bullets')
    expect(fixInput).toContain('MISSING DETAILS TO RESTORE')
    expect(fixInput).toContain('ARN-364941')

    const lossless = {
      title: null,
      text: '## Advisor Details\n- Name: Nitesh Patidar\n- Email: nitesh@example.com\n- Phone: +91 98201-12345\n- AMFI Reg: ARN-364941\n- Fee: ₹5,000 (due 12/03/2027)\n- Website: https://patidarfinancialfreedom.com/plan\n- Related: [[Tax Planning 2027]]\n\n## Tasks\n- [x] Verify KYC documents\n- [ ] Sign mandate',
      items: null, tags: null, reminders: null, message: null,
    }
    const ok = auditRestructurePreservation(body, checklist, lossless)
    expect(ok.passed).toBe(true)
    expect(ok.missingItems).toHaveLength(0)
  })

  it('Part C: matches Pick Notes multi-word keywords across title, body, checklist items & tag names', () => {
    const tags = new Map([['t1', { name: 'Clothing' }]])
    const n1 = newNote({ title: 'Basu Tailors', body: 'Sion East denim jeans', tagIds: ['t1'] })
    const n2 = newNote({ title: 'Office chairs', body: 'Mahim', checklist: [newChecklistItem('Test lumbar support')] })
    expect(matchesPickNotesQuery(n1, tags, 'basu clothing')).toBe(true)
    expect(matchesPickNotesQuery(n2, tags, 'lumbar chair')).toBe(true)
    expect(matchesPickNotesQuery(n2, tags, 'tailor')).toBe(false)
    expect(matchesPickNotesQuery(n2, tags, '   ')).toBe(true)
  })
})
