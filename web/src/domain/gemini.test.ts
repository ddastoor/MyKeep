import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import { buildPrompt, extractJson, parseReply, resolvePlan, shortIds } from './gemini'

describe('Gemini bridge', () => {
  it('uses short ids, longer only on a clash', () => {
    const m = shortIds(['abcdef12-3456', 'abcdef12-9999', 'zz-11'])
    expect(m.get('abcdef12-3456')).toBe('abcdef123456')
    expect(m.get('zz-11')).toBe('zz11')
  })
  it('writes the Android prompt format and splits long prompts into parts', () => {
    const n = newNote({ id: 'aaaaaaaa-1', title: 'Shopping', noteType: 'CHECKLIST', checklist: [newChecklistItem('Milk', { isChecked: true, sortOrder: 0 }), newChecklistItem('Eggs', { sortOrder: 1 })] })
    const [p] = buildPrompt([n], [], 'TODOS')
    expect(p.total).toBe(1)
    expect(p.text).toContain('=== note aaaaaaaa ===')
    expect(p.text).toContain('- [x] Milk\n- [ ] Eggs')
    expect(p.text).toContain('```mykeep')
    const many = Array.from({ length: 30 }, (_, i) => newNote({ id: `note${i}xxxxxxxx`, title: `N${i}`, body: 'x'.repeat(1000) }))
    const parts = buildPrompt(many, [], 'SUMMARIZE', '', [], 8000)
    expect(parts.length).toBeGreaterThan(1)
    expect(parts.every((x) => x.text.length <= 8000)).toBe(true)
    expect(parts.at(-1)!.text).toContain('That\'s every note')
  })
  it('reads the answer, forgiving trailing commas and a missing fence', () => {
    const reply = 'Done.\n```mykeep\n{"mykeep":1,"summary":"Tidied","update":[{"id":"aaaaaaaa","title":"Groceries",}],"create":[{"title":"To-dos","items":["[x] Call bank","Pay rent"]}],"archive":["bbbbbbbb"],}\n```'
    const r = parseReply(reply)
    expect(r.ok).toBe(true)
    if (!r.ok) return
    expect(r.reply.updates[0]).toMatchObject({ id: 'aaaaaaaa', title: 'Groceries' })
    expect(r.reply.creates[0].items).toEqual([{ text: 'Call bank', done: true }, { text: 'Pay rent', done: false }])
    expect(extractJson('blah {"mykeep": 1, "update": []} trailing')).toBe('{"mykeep": 1, "update": []}')
    expect(parseReply('You are helping me with notes from my notes app, MyKeep.').ok).toBe(false)
    expect(parseReply('no block here').ok).toBe(false)
  })
  it('matches ids by prefix, drops no-ops and skips unknown or trashed notes', () => {
    const a = newNote({ id: 'aaaaaaaa-1111', title: 'Shopping', body: 'milk' })
    const b = newNote({ id: 'bbbbbbbb-2222', title: 'Old' })
    const t = newNote({ id: 'cccccccc-3333', title: 'Gone', isTrashed: true })
    const plan = resolvePlan({
      summary: 's',
      updates: [{ id: 'aaaaaaaa', title: 'Groceries', addTags: [] }, { id: 'bbbbbbbb', title: 'Old', addTags: [] }, { id: 'cccccccc', title: 'x', addTags: [] }, { id: 'zzzzzzzz', title: 'x', addTags: [] }],
      creates: [], archiveIds: ['bbbbbbbb'],
    }, [a, b, t], [])
    expect(plan.changes.map((c) => c.key)).toEqual(['edit:aaaaaaaa-1111', 'archive:bbbbbbbb-2222'])
    expect(plan.skipped).toHaveLength(2)
  })
})
