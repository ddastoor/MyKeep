import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote, type Tag } from '../model'
import {
  addClip, askGeminiPrompt, askMyKeep, buildGraph, dailySummary, extractEntities, followUpOptions, habitDays, habitGrid, habitStats,
  journalKey, journalPrompt, latestClip, matchesSearch, moveCard, normalizeDashboard, noteStats, orderBetween, parseCover, parseReceipt,
  parseSearch, pushRecentSearch, randomNote, receiptTitle, relatedNotes, resurfacedNote, searchSuggestions, splitPassages, suggestTags,
  toggleHabitDay, tokenize,
} from './insights'

const at = (y: number, m: number, d: number, h = 12, min = 0) => new Date(y, m - 1, d, h, min).getTime()
const tag = (id: string, name: string): Tag => ({ id, name, parentId: null, colorHex: 0, createdAt: 0 })

describe('text', () => {
  it('tokenizes without stop words and folds plurals', () => {
    expect(tokenize("The receipts for Mum's passport renewal")).toEqual(['receipt', 'mum', 'passport', 'renewal'])
    expect(tokenize('Batteries and glasses')).toEqual(['battery', 'glass'])
  })
  it('splits passages on sentences and list lines', () => {
    expect(splitPassages('First point. Second point!\n- item one\n[x] done thing\n\n')).toEqual(['First point.', 'Second point!', 'item one', 'done thing'])
  })
})

describe('Ask MyKeep', () => {
  const notes = [
    newNote({ id: 'wifi', title: 'Home wifi', body: 'The router password is blue-falcon-42. Router is in the hall cupboard.' }),
    newNote({ id: 'car', title: 'Car service', body: 'Car insurance renews on 3 March. Policy number HX-4411.' }),
    newNote({ id: 'shop', title: 'Groceries', noteType: 'CHECKLIST', checklist: [newChecklistItem('milk'), newChecklistItem('router batteries')] }),
    newNote({ id: 'secret', title: 'Bank', body: 'router password is not here', isLocked: true }),
    newNote({ id: 'old', title: 'Old wifi', body: 'router password was hunter2', isTrashed: true }),
  ]
  it('finds the passage that answers the question and cites its note', () => {
    const r = askMyKeep(notes, 'What is the wifi router password?')
    expect(r.sources[0].noteId).toBe('wifi')
    expect(r.answer[0]).toBe('The router password is blue-falcon-42.')
    expect(r.sources[0].passages[0].text).toBe('The router password is blue-falcon-42.')
    expect(r.sources.map((s) => s.noteId)).not.toContain('secret')
    expect(r.sources.map((s) => s.noteId)).not.toContain('old')
  })
  it('answers from checklist items too', () => {
    expect(askMyKeep(notes, 'when does the insurance renew').sources[0].noteId).toBe('car')
    expect(askMyKeep(notes, 'milk').sources[0].noteId).toBe('shop')
  })
  it('returns nothing for stop words only', () => {
    expect(askMyKeep(notes, 'what is the').sources).toEqual([])
  })
  it('builds a cited prompt for Gemini', () => {
    const p = askGeminiPrompt(askMyKeep(notes, 'router password'))
    expect(p).toContain('Question: router password')
    expect(p).toContain('[1] Home wifi')
    expect(p).toContain('- The router password is blue-falcon-42.')
  })
})

describe('related notes and tag suggestions', () => {
  const tags = [tag('t1', 'Travel'), tag('t2', 'Recipes')]
  const trip = newNote({ id: 'a', title: 'Goa trip', body: 'Flights to Goa, beach hotel booking, packing sunscreen', tagIds: ['t1'] })
  const notes = [
    trip,
    newNote({ id: 'b', title: 'Goa hotel', body: 'Beach hotel booking confirmation for Goa', tagIds: ['t1'] }),
    newNote({ id: 'c', title: 'Pasta', body: 'Tomato sauce, garlic, basil', tagIds: ['t2'] }),
    newNote({ id: 'd', title: 'Packing', body: 'sunscreen, hat, beach towel, flights printout' }),
    newNote({ id: 'e', title: 'Linked', body: 'see [[Goa trip]] beach hotel' }),
  ]
  it('ranks similar notes with reasons and skips unrelated ones', () => {
    const r = relatedNotes(trip, notes, tags)
    expect(r[0].note.id).toBe('b')
    expect(r[0].reasons[0]).toBe('#Travel')
    expect(r.map((x) => x.note.id)).toContain('d')
    expect(r.map((x) => x.note.id)).not.toContain('c')
  })
  it('leaves out notes this note already links to', () => {
    const linking = notes[4]
    expect(relatedNotes(linking, notes, tags).map((x) => x.note.id)).not.toContain('a')
  })
  it('suggests tags from similar notes', () => {
    expect(suggestTags(notes[3], notes, tags).map((t) => t.name)).toEqual(['Travel'])
    expect(suggestTags(newNote({ body: 'new recipe idea' }), notes, tags).map((t) => t.name)).toEqual(['Recipes'])
  })
})

describe('entities', () => {
  const e = extractEntities(
    'Met Dr. Sharma in New Delhi on 12 Dec 2026 about the lease. Call @Shehnaz tomorrow on +91 98765 43210 or mail shehnaz@example.com. ' +
    'Deposit ₹25,000 and $40 fee, details at https://example.com/lease. Lease lease lease renewal.',
  )
  it('finds people, places, dates and contacts', () => {
    expect(e.people).toEqual(['Shehnaz', 'Sharma'])
    expect(e.places).toEqual(['New Delhi'])
    expect(e.dates).toEqual(['12 Dec 2026', 'tomorrow'])
    expect(e.amounts).toEqual(['₹25,000', '$40'])
    expect(e.emails).toEqual(['shehnaz@example.com'])
    expect(e.phones).toEqual(['+91 98765 43210'])
    expect(e.links).toEqual(['https://example.com/lease'])
    expect(e.topics[0]).toBe('lease')
  })
})

describe('knowledge graph', () => {
  const notes = [
    newNote({ id: 'a', title: 'Alpha', body: 'see [[Beta]]' }),
    newNote({ id: 'b', title: 'Beta', body: 'garden roses pruning' }),
    newNote({ id: 'c', title: 'Gamma', body: 'garden roses pruning schedule' }),
    newNote({ id: 'd', title: 'Delta', body: 'unrelated', tagIds: ['t'] }),
    newNote({ id: 'e', title: 'Eps', body: 'other', tagIds: ['t'] }),
  ]
  it('connects links, similar notes and shared tags, laid out the same every time', () => {
    const g = buildGraph(notes)
    expect(g.nodes).toHaveLength(5)
    expect(g.edges.find((e) => e.from === 'a' && e.to === 'b')?.kind).toBe('link')
    expect(g.edges.find((e) => e.from === 'b' && e.to === 'c')?.kind).toBe('similar')
    expect(g.edges.find((e) => e.from === 'd' && e.to === 'e')?.kind).toBe('tag')
    expect(buildGraph(notes).nodes).toEqual(g.nodes)
    for (const n of g.nodes) { expect(n.x).toBeGreaterThanOrEqual(20); expect(n.x).toBeLessThanOrEqual(980) }
  })
})

describe('search', () => {
  it('parses phrases and in:all', () => {
    expect(parseSearch('"blue falcon" router in:all')).toEqual({ terms: ['router'], phrases: ['blue falcon'], everywhere: true, text: '"blue falcon" router in:all' })
  })
  it('matches exact phrases only as written', () => {
    const n = newNote({ body: 'the blue  falcon flies', attachments: [{ id: 'x', type: 'IMAGE', caption: '', mimeType: '', durationMs: 0, createdAt: 0, transcript: 'TOTAL 450.00' }] })
    expect(matchesSearch(n, parseSearch('"blue falcon"'))).toBe(true)
    expect(matchesSearch(n, parseSearch('"falcon blue"'))).toBe(false)
    expect(matchesSearch(n, parseSearch('falcon blue'))).toBe(true)
    expect(matchesSearch(n, parseSearch('total 450'))).toBe(true)
  })
  it('keeps recent searches unique and short', () => {
    let r: string[] = []
    for (const q of ['a', 'wifi', 'tax', 'WIFI']) r = pushRecentSearch(r, q, 2)
    expect(r).toEqual(['WIFI', 'tax'])
  })
  it('suggests recent searches, tags, titles and words', () => {
    const notes = [newNote({ title: 'Passport renewal', body: 'passport photos needed' })]
    const s = searchSuggestions('pa', notes, [tag('t', 'Packing')], ['pasta recipe', 'tax'])
    expect(s.map((x) => `${x.kind}:${x.text}`)).toEqual(['recent:pasta recipe', 'tag:Packing', 'title:Passport renewal', 'word:passport'])
  })
})

describe('receipts', () => {
  it('reads merchant, date and total', () => {
    const r = parseReceipt('FRESH MART\nGST No 29ABC\nDate: 18/12/2026\nMilk 2 x 30.00 60.00\nBread 45.00\nSubtotal 105.00\nCGST 2.50\nTOTAL ₹ 110.00\nPaid by card')
    expect(r).toEqual({ merchant: 'FRESH MART', date: '18/12/2026', total: '110.00', currency: '₹' })
    expect(receiptTitle(r!)).toBe('FRESH MART · ₹110.00 · 18/12/2026')
  })
  it('ignores text that is not a receipt', () => {
    expect(parseReceipt('Shopping list: milk, bread, total of 3 things')).toBeNull()
  })
})

describe('habits', () => {
  const now = at(2026, 12, 19, 20)
  it('toggles days and keeps other lines', () => {
    let body = 'Drink 2 litres'
    body = toggleHabitDay(body, '2026-12-18')
    body = toggleHabitDay(body, '2026-12-19')
    expect(body).toBe('Drink 2 litres\n✓ 2026-12-19\n✓ 2026-12-18')
    expect(toggleHabitDay(body, '2026-12-19')).toBe('Drink 2 litres\n✓ 2026-12-18')
  })
  it('counts streaks', () => {
    const n = newNote({ body: '✓ 2026-12-18\n✓ 2026-12-17\n✓ 2026-12-16\n✓ 2026-12-10\n✓ 2026-12-09' })
    const s = habitStats(habitDays(n), now)
    expect(s).toEqual({ current: 3, longest: 3, doneToday: false, last30: 5 })
  })
  it('builds a Monday-first grid ending this week', () => {
    const g = habitGrid(2, now)
    expect(g[1][0]).toBe('2026-12-14')
    expect(g[1][6]).toBe('2026-12-20')
    expect(g[0][0]).toBe('2026-12-07')
  })
})

describe('journal, discovery and follow-ups', () => {
  const now = at(2026, 12, 19, 10)
  it('keys and prompts by day', () => {
    expect(journalKey(now)).toBe('journal:2026-12-19')
    expect(journalPrompt(now)).toBe(journalPrompt(at(2026, 12, 19, 23)))
    expect(journalPrompt(now)).not.toBe(journalPrompt(at(2026, 12, 20, 10)))
  })
  it('picks random and resurfaced notes from readable notes', () => {
    const old = newNote({ id: 'o', title: 'Old idea', createdAt: at(2026, 1, 1) })
    const notes = [old, newNote({ id: 'n', title: 'New', createdAt: now }), newNote({ id: 'l', title: 'Locked', isLocked: true, createdAt: at(2025, 1, 1) })]
    expect(resurfacedNote(notes, now)?.id).toBe('o')
    expect(randomNote(notes, 0.99, 'o')?.id).toBe('n')
    expect(randomNote([], 0.5)).toBeNull()
  })
  it('offers follow-ups at 9 am', () => {
    const f = followUpOptions(now)
    expect(f.map((x) => x.at)).toEqual([at(2026, 12, 22, 9), at(2026, 12, 26, 9), at(2027, 1, 2, 9)])
  })
})

describe('stats and daily summary', () => {
  const now = at(2026, 12, 19, 10)
  const notes = [
    newNote({ title: 'A', body: 'one two three', createdAt: at(2026, 12, 19), updatedAt: at(2026, 12, 19), tagIds: ['t'] }),
    newNote({ title: 'B', createdAt: at(2026, 12, 18), updatedAt: at(2026, 12, 18), reminderTimeMillis: at(2026, 12, 19, 15) }),
    newNote({ title: 'C', createdAt: at(2026, 6, 1), updatedAt: at(2026, 6, 1), reminderTimeMillis: at(2026, 12, 1, 9) }),
    newNote({ title: 'Water', sourceFingerprint: 'habit', body: '✓ 2026-12-18', createdAt: at(2026, 12, 1), updatedAt: at(2026, 12, 1) }),
    newNote({ sourceFingerprint: 'daily:2026-12-19', noteType: 'CHECKLIST', checklist: [newChecklistItem('call bank'), newChecklistItem('done', { isChecked: true })], createdAt: now, updatedAt: now }),
  ]
  it('counts activity', () => {
    const s = noteStats(notes, [tag('t', 'Work')], now)
    expect(s.total).toBe(5)
    expect(s.perMonth[11]).toEqual({ label: 'Dec 26', count: 4 })
    expect(s.perMonth[5].count).toBe(1)
    expect(s.topTags).toEqual([{ name: 'Work', count: 1 }])
    expect(s.currentStreak).toBe(2)
  })
  it('summarises today', () => {
    const d = dailySummary(notes, now)
    expect(d.dueToday.map((n) => n.title)).toEqual(['B'])
    expect(d.overdue.map((n) => n.title)).toEqual(['C'])
    expect(d.openTasks.map((t) => t.text)).toEqual(['call bank'])
    expect(d.habitsLeft.map((n) => n.title)).toEqual(['Water'])
  })
  it('keeps the dashboard order', () => {
    expect(normalizeDashboard(null)[0]).toBe('today')
    expect(normalizeDashboard(['stats', 'nope', 'today'])).toEqual(['stats', 'today'])
    expect(moveCard(['today', 'stats'], 'stats', -1)).toEqual(['stats', 'today'])
  })
})

describe('covers, order and clipboard', () => {
  it('parses covers', () => {
    const n = newNote({ attachments: [{ id: 'img1', type: 'IMAGE', caption: '', mimeType: 'image/jpeg', durationMs: 0, createdAt: 0, transcript: '' }] })
    expect(parseCover('img:img1', n)).toEqual({ kind: 'image', attachmentId: 'img1' })
    expect(parseCover('img:gone', n)).toBeNull()
    expect(parseCover('grad:ocean')?.kind).toBe('gradient')
    expect(parseCover('grad:nope')).toBeNull()
  })
  it('orders between neighbours', () => {
    expect(orderBetween(1, 2)).toBe(1.5)
    expect(orderBetween(null, 2)).toBe(1)
    expect(orderBetween(5, null)).toBe(6)
  })
  it('keeps the newest clips first', () => {
    let body = ''
    body = addClip(body, 'first', 'Web', at(2026, 12, 19, 9, 5))
    body = addClip(body, 'second\nline', 'Pixel 8', at(2026, 12, 19, 9, 6))
    expect(latestClip(body)).toEqual({ header: 'From Pixel 8 · 2026-12-19 09:06', text: 'second\nline' })
    expect(addClip(body, 'x', 'Web', 0, 2).split('---').length).toBe(2)
  })
})

describe('map', () => {
  it('projects like OpenStreetMap tiles', async () => {
    const { project, fitMap, visibleTiles } = await import('./insights')
    const [x, y] = project(0, 0, 1)
    expect([x, y]).toEqual([256, 256])
    const f = fitMap([{ lat: 19.07, lng: 72.87 }, { lat: 18.52, lng: 73.85 }], 800, 600)
    expect(f.zoom).toBe(10)
    const t = visibleTiles(1, 256, 256, 512, 512)
    expect(t).toHaveLength(4)
    expect(t[0]).toMatchObject({ left: 0, top: 0, url: 'https://tile.openstreetmap.org/1/0/0.png' })
  })
})
