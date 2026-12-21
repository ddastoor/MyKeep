import { afterEach, describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import { anthropicResearchReply, anthropicSearchTool, geminiResearchReply, geminiResearchRequest, openaiResearchReply, resetBackupKeyForTests, resetBusyForTests, setFetchForTests } from './providers'
import { MAX_CANDIDATES, asMarkdown, buildDeepInput, buildDeepPrompt, cached, candidates, cleanFallbackSummary, clearCache, fromSources, parseDeep, remember, runDeepInsights, snippet } from './deepInsights'

const cfg = { provider: 'gemini' as const, model: 'gemini-flash-latest', apiKey: 'k' }
const off = { mask: false, maskNames: false }

describe('Deeper insights', () => {
  afterEach(() => {
    setFetchForTests((...a) => fetch(...a))
    resetBackupKeyForTests()
    resetBusyForTests()
  })
  const me = newNote({ title: 'Goa trip', body: 'Flights booked for 12 March. Pay hotel deposit. Call +91 98765 43210.', updatedAt: 10 })
  const beach = newNote({ title: 'Beach packing list', noteType: 'CHECKLIST', checklist: [newChecklistItem('Sunscreen'), newChecklistItem('Towel', { sortOrder: 1 })], updatedAt: 9 })
  const locked = newNote({ title: 'Passport number', body: 'X123', isLocked: true, updatedAt: 8 })
  const sensitive = newNote({ title: 'Bank', body: 'pin', sensitiveKey: 'k', updatedAt: 7 })
  const trashed = newNote({ title: 'Old', body: 'gone', isTrashed: true, updatedAt: 6 })

  it('never offers locked, sensitive, trashed notes or the note itself, and uses short keys', () => {
    const c = candidates(me, [me, beach, locked, sensitive, trashed])
    expect(c.map((x) => x.note.id)).toEqual([beach.id])
    expect(c[0].key).toBe('n1')
    const input = buildDeepInput('Title: Goa trip', c)
    expect(input).toContain('n1 | Beach packing list | Sunscreen Towel')
    expect(input).not.toContain(beach.id)
    expect(input).not.toContain('Passport')
  })

  it('offers word matches first, however old, then the newest notes', () => {
    const dell = newNote({ title: 'Keyboard', body: 'Dell KB216 wired multimedia keyboard', updatedAt: 1000 })
    const hp = newNote({ title: 'Hp keyboard', body: 'HP wired keyboard for the office', updatedAt: 1 })
    const many = Array.from({ length: MAX_CANDIDATES + 10 }, (_, i) => newNote({ title: `N${i}`, body: `unrelated ${i} `.repeat(30), updatedAt: 100 + i }))
    const c = candidates(dell, [dell, hp, ...many])
    expect(c).toHaveLength(MAX_CANDIDATES)
    expect(c[0].note.id).toBe(hp.id)
    expect(snippet(many[0]).length).toBeLessThanOrEqual(160)
  })

  it('reads the JSON, maps keys back, keeps only links to sites it searched, and checks suggestions', () => {
    const c = candidates(me, [beach])
    const sources = [{ title: 'dell.com', url: 'https://vertexaisearch.cloud.google.com/grounding-api-redirect/abc' }]
    const raw = 'Here is what I found.\n```json\n' + JSON.stringify({
      summary: 'A Goa beach trip.', kind: 'event',
      facts: [{ label: 'Flight', value: '12 March' }, { label: '', value: 'x' }],
      links: [{ title: 'Dell support', url: 'https://www.dell.com/support', why: 'drivers' }, { title: 'Made up', url: 'https://example.org/fake' }],
      suggestions: [{ text: 'Remind me', type: 'reminder', at: '2099-03-10T09:00' }, { text: 'Link packing', type: 'link_note', id: 'n1' }, { text: 'No date', type: 'reminder' }],
      related: [{ id: 'n1', why: 'same trip' }, { id: 'n9' }], tags: ['#travel', 'Goa'], dates: [{ what: 'Flight', at: '2099-03-12T09:00' }], todos: ['Pay deposit'],
    }) + '\n```'
    const r = parseDeep(raw, c, ['goa'], sources)!
    expect(r.summary).toBe('A Goa beach trip.')
    expect(r.facts).toEqual([{ label: 'Flight', value: '12 March' }])
    expect(r.links.map((l) => l.url)).toEqual(['https://www.dell.com/support'])
    expect(r.suggestions.map((s) => s.type)).toEqual(['reminder', 'link_note', 'tip'])
    expect(r.suggestions[1].noteId).toBe(beach.id)
    expect(r.related).toEqual([{ noteId: beach.id, why: 'same trip' }])
    expect(r.tags).toEqual(['travel'])
    expect(parseDeep('no json here', c)).toBeNull()
    expect(fromSources('https://support.dell.com/x', [{ title: 'dell.com', url: 'https://redirect.example/1' }])).toBe(true)
    expect(asMarkdown(r)).toBe('## From the web\n- **Flight:** 12 March\n- [Dell support](https://www.dell.com/support)')
  })

  it('reads web sources from each provider', () => {
    const g = geminiResearchReply({ candidates: [{ content: { parts: [{ text: 'ok' }] }, groundingMetadata: { webSearchQueries: ['dell kb216 specs'], groundingChunks: [{ web: { uri: 'https://r/1', title: 'dell.com' } }], searchEntryPoint: { renderedContent: '<div>chips</div>' } } }] })
    expect(g).toEqual({ text: 'ok', sources: [{ url: 'https://r/1', title: 'dell.com' }], queries: ['dell kb216 specs'], searchWidget: '<div>chips</div>' })
    const o = openaiResearchReply({ output: [{ type: 'web_search_call', action: { type: 'search', query: 'kb216' } }, { type: 'message', content: [{ type: 'output_text', text: 'hi', annotations: [{ type: 'url_citation', url: 'https://dell.com/a', title: 'Dell' }] }] }] })
    expect(o.sources).toEqual([{ url: 'https://dell.com/a', title: 'Dell' }])
    expect(o.queries).toEqual(['kb216'])
    const a = anthropicResearchReply([
      { type: 'server_tool_use', name: 'web_search', input: { query: 'kb216' } },
      { type: 'web_search_tool_result', content: [{ type: 'web_search_result', url: 'https://b.com', title: 'B' }, { type: 'web_search_result', url: 'https://a.com', title: 'A' }] },
      { type: 'text', text: 'It has ', citations: [] }, { type: 'text', text: 'chiclet keys.', citations: [{ type: 'web_search_result_location', url: 'https://a.com', title: 'A' }] },
    ])
    expect(a.text).toBe('It has chiclet keys.')
    expect(a.sources.map((s) => s.url)).toEqual(['https://a.com', 'https://b.com'])
    expect(anthropicSearchTool('claude-opus-5-5').type).toBe('web_search_20260318')
    expect(anthropicSearchTool('claude-3-haiku').type).toBe('web_search_20250305')
  })

  it('asks for web research with the user\'s tags and today\'s date', () => {
    const p = buildDeepPrompt(['travel', 'work'], new Date(2026, 11, 20).getTime())
    expect(p).toContain('2026-12-20')
    expect(p).toContain('travel, work')
    expect(p).toContain('search the web')
    expect(p).toContain('[phone 1]')
  })

  it('refuses a locked note before sending anything', async () => {
    let calls = 0
    setFetchForTests((async () => { calls++; return new Response('{}') }) as typeof fetch)
    await expect(runDeepInsights(cfg, locked, [me], [], [], [], off)).rejects.toThrow(/never sent/)
    expect(calls).toBe(0)
  })

  it('sends one grounded request, masks personal details when asked, and puts them back', async () => {
    let body: any = null
    setFetchForTests((async (_u: unknown, init?: RequestInit) => {
      body = JSON.parse(String(init?.body))
      const json = { summary: 'Trip; call [phone 1] to confirm', related: [{ id: 'n1', why: 'same trip' }], tags: [], dates: [], todos: [], facts: [], links: [], suggestions: [] }
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: '```json\n' + JSON.stringify(json) + '\n```' }] }, groundingMetadata: { groundingChunks: [{ web: { uri: 'https://r/1', title: 'goa.gov.in' } }] } }] }), { status: 200 })
    }) as typeof fetch)
    const r = await runDeepInsights(cfg, me, [me, beach, locked], [], [], [], { mask: true, maskNames: false })
    expect(r.related).toEqual([{ noteId: beach.id, why: 'same trip' }])
    expect(r.summary).toBe('Trip; call +91 98765 43210 to confirm')
    expect(r.sources).toEqual([{ url: 'https://r/1', title: 'goa.gov.in' }])
    expect(body.tools).toEqual([{ google_search: {} }])
    expect(JSON.stringify(body)).not.toContain('98765')
    expect(JSON.stringify(body)).toContain('[phone 1]')
    expect(JSON.stringify(body)).not.toContain('Passport')
    expect(r.masked).toEqual([{ kind: 'phone', value: '+91 98765 43210', token: '[phone 1]' }])
  })

  it('handles edge cases: sensitive notes, unsafe URLs, multiple code fences, plain-text fallback, caps and cache invalidation', async () => {
    // URL validation rejects unsafe schemes, empty inputs, and lookalike suffix domains.
    const src = [{ title: 'www.dell.com', url: 'https://redirect.example/1' }]
    expect(fromSources('javascript:alert(1)', src)).toBe(false)
    expect(fromSources('ftp://dell.com/driver', src)).toBe(false)
    expect(fromSources('data:text/html,hi', src)).toBe(false)
    expect(fromSources('https://evil-dell.com/phish', src)).toBe(false)
    expect(fromSources('', src)).toBe(false)
    expect(fromSources('https://dell.com/ok', [])).toBe(false)
    expect(fromSources('https://support.dell.com/kb216', src)).toBe(true)

    // Multiple code fences: uses the last JSON block; enforces caps; downgrades incomplete suggestions; falls back link title to host.
    const c = candidates(me, [beach])
    const big = {
      summary: 'Summary text',
      facts: Array.from({ length: 15 }, (_, i) => ({ label: `L${i}`, value: `V${i}` })),
      links: [
        { title: '', url: 'https://dell.com/p1', why: 'a' },
        { title: 'Dup', url: 'https://dell.com/p1', why: 'dup' },
        ...Array.from({ length: 8 }, (_, i) => ({ title: `T${i}`, url: `https://dell.com/u${i}`, why: '' })),
      ],
      suggestions: [
        { text: 'Missing todo value', type: 'todo' },
        { text: 'Missing tag value', type: 'tag' },
        { text: 'Unknown link note', type: 'link_note', id: 'n99' },
        { text: 'Valid tip', type: 'tip' },
        { text: 'Fifth', type: 'tip' },
        { text: 'Sixth dropped', type: 'tip' },
      ],
      tags: ['a', 'b', 'c', 'd'],
    }
    const multiFence = '```json\n{"summary":"ignored"}\n```\nFinal:\n```json\n' + JSON.stringify(big) + '\n```'
    const parsed = parseDeep(multiFence, c, [], src)!
    expect(parsed.summary).toBe('Summary text')
    expect(parsed.facts).toHaveLength(12)
    expect(parsed.links).toHaveLength(6)
    expect(parsed.links[0].title).toBe('dell.com')
    expect(parsed.suggestions).toHaveLength(5)
    expect(parsed.suggestions.slice(0, 3).map((s) => s.type)).toEqual(['tip', 'tip', 'tip'])
    expect(parsed.tags).toEqual(['a', 'b', 'c'])
    expect(parseDeep('{broken json', c)).toBeNull()
    expect(asMarkdown({ facts: [{ label: 'A', value: '1' }], links: [] })).toBe('## From the web\n- **A:** 1')

    // Sensitive note (own password) is also refused before any network request.
    let calls = 0
    setFetchForTests((async () => { calls++; return new Response('{}') }) as typeof fetch)
    await expect(runDeepInsights(cfg, sensitive, [me], [], [], [], off)).rejects.toThrow(/never sent/)
    expect(calls).toBe(0)

    // Plain-text reply without JSON falls back to summary and still unmasks PII; empty reply throws.
    setFetchForTests((async () => new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: 'Call [phone 1] for help.' }] } }] }), { status: 200 })) as typeof fetch)
    const fallback = await runDeepInsights(cfg, me, [me, beach], [], [], [], { mask: true, maskNames: false })
    expect(fallback.summary).toBe('Call +91 98765 43210 for help.')

    setFetchForTests((async () => new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: '   ' }] } }] }), { status: 200 })) as typeof fetch)
    await expect(runDeepInsights(cfg, me, [me], [], [], [], off)).rejects.toThrow(/empty answer/)

    // Cache invalidates when note.updatedAt changes or clearCache() is called.
    clearCache()
    remember(me, fallback)
    expect(cached(me)).toBe(fallback)
    expect(cached({ ...me, updatedAt: me.updatedAt + 1 })).toBeNull()
    clearCache()
    expect(cached(me)).toBeNull()
  })

  it('switches to the backup AI key when the main key is out of credits or quota', async () => {
    const keysSeen: string[] = []
    setFetchForTests((async (_url: RequestInfo | URL, init?: RequestInit) => {
      const headers = (init?.headers ?? {}) as Record<string, string>
      const k = headers['x-goog-api-key'] ?? ''
      keysSeen.push(k)
      if (k === 'main-exhausted') {
        return new Response(JSON.stringify({ error: { message: 'RESOURCE_EXHAUSTED: quota exceeded' } }), { status: 429 })
      }
      return new Response(JSON.stringify({
        candidates: [{ content: { parts: [{ text: JSON.stringify({ summary: 'Answered via backup key.', kind: 'topic', facts: [{ label: 'Status', value: 'OK' }], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [] }) }] } }],
      }), { status: 200 })
    }) as typeof fetch)

    const backupCfg = { provider: 'gemini' as const, model: 'gemini-flash-latest', apiKey: 'main-exhausted', backupKey: 'backup-ok' }
    const first = await runDeepInsights(backupCfg, me, [me, beach], [], [], [], off)
    expect(first.usedBackupKey).toBe(true)
    expect(first.summary).toBe('Answered via backup key.')
    expect(keysSeen).toEqual(['main-exhausted', 'backup-ok'])

    // Subsequent call within the 10-minute cooldown goes straight to the backup key.
    const second = await runDeepInsights(backupCfg, me, [me, beach], [], [], [], off)
    expect(second.usedBackupKey).toBe(true)
    expect(keysSeen).toEqual(['main-exhausted', 'backup-ok', 'backup-ok'])
  })

  it('recovers truncated JSON, inner triple-backticks, invalid escapes, trailing commas, and unescaped quotes without showing raw JSON', () => {
    // 1. Exact reproduction of truncated ```json response (no closing quote, brace, or fence).
    const truncatedSummary = '```json\n{\n  "summary": "This note specifies building a C WebAssembly module targeting WASI (`wasm32-wasi`) without `main` using Zig 0.15.2 on Debian Linux. Data exchange uses `TextEncoder`'
    const r1 = parseDeep(truncatedSummary, [])!
    expect(r1.summary).toMatch(/^This note specifies building a C WebAssembly module/)
    expect(r1.summary).not.toContain('```json')

    // 2. Truncated mid-facts array right after a colon recovers summary, kind, and completed facts.
    const truncatedMidFact = '```json\n{\n  "summary": "Building a C WASI library with Zig 0.15.2.",\n  "kind": "topic",\n  "facts": [\n    {"label": "Target", "value": "wasm32-wasi"},\n    {"label": "Mode", "value": "-mexec-model=reactor"},\n    {"label": "Cut off", "value":'
    const r2 = parseDeep(truncatedMidFact, [])!
    expect(r2.summary).toBe('Building a C WASI library with Zig 0.15.2.')
    expect(r2.kind).toBe('topic')
    expect(r2.facts).toEqual([
      { label: 'Target', value: 'wasm32-wasi' },
      { label: 'Mode', value: '-mexec-model=reactor' },
    ])

    // 3. Inner triple backticks + invalid escapes + literal newline + trailing commas + unescaped inner quotes + trailing non-insight JSON object.
    const messy = [
      'Here is the analysis for {wasm}:',
      '```json',
      '{',
      '  "summary": "Run ```zig cc -target wasm32-wasi``` in "reactor" mode.',
      'Path C:\\Users\\demo\\x00\\0 works.",',
      '  "kind": "topic",',
      '  "facts": [',
      '    {"label": "Regex", "value": "\\d+\\s+\\w+",},',
      '  ],',
      '  "todos": ["Verify `_initialize` export",],',
      '}',
      '```',
      'Example stub: {"env": {}}',
    ].join('\n')
    const r3 = parseDeep(messy, [])!
    expect(r3.summary).toContain('```zig cc -target wasm32-wasi```')
    expect(r3.summary).toContain('"reactor"')
    expect(r3.summary).toContain('C:\\Users\\demo\\x00\\0')
    expect(r3.facts).toEqual([{ label: 'Regex', value: '\\d+\\s+\\w+' }])
    expect(r3.todos).toEqual(['Verify `_initialize` export'])

    // 4. Last-resort fallback strips raw ```json wrapper while preserving plain text answers.
    expect(cleanFallbackSummary('```json\n{"summary": "Clean summary text"')).toBe('Clean summary text')
    expect(cleanFallbackSummary('Plain answer text')).toBe('Plain answer text')

    // 5. Gemini research request explicitly sets maxOutputTokens to avoid premature truncation.
    expect(geminiResearchRequest('sys', 'note').generationConfig.maxOutputTokens).toBeGreaterThanOrEqual(8000)
  })
})
