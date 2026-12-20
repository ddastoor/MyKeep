import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import { setFetchForTests } from './providers'
import { MAX_CANDIDATES, buildDeepInput, buildDeepPrompt, candidates, parseDeep, runDeepInsights, snippet } from './deepInsights'

const cfg = { provider: 'gemini' as const, model: 'gemini-flash-latest', apiKey: 'k' }

describe('Deeper insights', () => {
  const me = newNote({ title: 'Goa trip', body: 'Flights booked for 12 March. Pay hotel deposit.', updatedAt: 10 })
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

  it('caps the candidates and their length', () => {
    const many = Array.from({ length: MAX_CANDIDATES + 10 }, (_, i) => newNote({ title: `N${i}`, body: 'x'.repeat(500), updatedAt: i }))
    const c = candidates(me, many)
    expect(c).toHaveLength(MAX_CANDIDATES)
    expect(c[0].note.title).toBe(`N${MAX_CANDIDATES + 9}`)
    expect(snippet(many[0]).length).toBeLessThanOrEqual(160)
  })

  it('reads the JSON, maps keys back to notes and drops unknown ids and tags already on the note', () => {
    const c = candidates(me, [beach])
    const r = parseDeep('```json\n{"summary":"Planning a Goa beach trip.","related":[{"id":"n1","why":"packing for it"},{"id":"n9","why":"?"},{"id":"n1","why":"dup"}],"tags":["#travel","Goa"],"dates":[{"what":"Flight","at":"2027-03-12T09:00"},{"what":"bad"}],"todos":["Pay hotel deposit",{"text":"Pack"}]}\n```', c, ['goa'])
    expect(r).toEqual({
      summary: 'Planning a Goa beach trip.',
      related: [{ noteId: beach.id, why: 'packing for it' }],
      tags: ['travel'],
      dates: [{ what: 'Flight', at: '2027-03-12T09:00' }],
      todos: ['Pay hotel deposit', 'Pack'],
    })
    expect(parseDeep('no json here', c)).toBeNull()
  })

  it('asks for JSON with the user\'s tags and today\'s date', () => {
    const p = buildDeepPrompt(['travel', 'work'], new Date(2026, 11, 20).getTime())
    expect(p).toContain('2026-12-20')
    expect(p).toContain('travel, work')
    expect(p).toContain('"related"')
  })

  it('refuses a locked note before sending anything', async () => {
    let calls = 0
    setFetchForTests((async () => { calls++; return new Response('{}') }) as typeof fetch)
    await expect(runDeepInsights(cfg, locked, [me], [], [])).rejects.toThrow(/never sent/)
    expect(calls).toBe(0)
  })

  it('sends one JSON request and returns the parsed answer', async () => {
    let body: any = null
    setFetchForTests((async (_u: unknown, init?: RequestInit) => {
      body = JSON.parse(String(init?.body))
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: '{"summary":"Trip","related":[{"id":"n1","why":"same trip"}],"tags":[],"dates":[],"todos":[]}' }] } }] }), { status: 200 })
    }) as typeof fetch)
    const r = await runDeepInsights(cfg, me, [me, beach, locked], [], [])
    expect(r.related).toEqual([{ noteId: beach.id, why: 'same trip' }])
    expect(body.generationConfig.responseMimeType).toBe('application/json')
    expect(JSON.stringify(body)).not.toContain('Passport')
  })
})
