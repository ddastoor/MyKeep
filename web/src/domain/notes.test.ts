import { describe, expect, it } from 'vitest'
import {
  classifyAisle, AISLES, findDuplicates, mergeNotes, nextResetAfter, parseRecurrence, renameLinks,
  activeLinkQuery, diffLines, hasNoteLink, linkedTitleKeys, noteAlreadyLinks, appendLinkIfMissing,
  linkSuggestions, outgoingLinks, normalizeTitle,
} from './notes'
import { parseSmartDate } from './smartDate'
import { newChecklistItem, newNote } from '../model'

describe('domain ports', () => {
  it('parses recurrence rules like the Android app', () => {
    expect(parseRecurrence('WEEKLY:2')).toEqual({ kind: 'WEEKLY', dayOfWeek: 2 })
    expect(parseRecurrence('bogus')).toBeNull()
    const fri = new Date(2026, 11, 18, 15).getTime() // Friday
    const next = new Date(nextResetAfter({ kind: 'WEEKLY', dayOfWeek: 2 }, fri))
    expect(next.getDay()).toBe(1)
    expect(next.getHours()).toBe(0)
    const m = new Date(nextResetAfter({ kind: 'MONTHLY', dayOfMonth: 31 }, new Date(2027, 1, 2).getTime()))
    expect(m.getMonth()).toBe(1)
    expect(m.getDate()).toBe(28)
  })
  it('classifies groceries by aisle', () => {
    expect(AISLES[classifyAisle('frozen peas')]).toBe('Frozen')
    expect(AISLES[classifyAisle('peanut butter')]).toBe('Pantry')
    expect(AISLES[classifyAisle('shampoo')]).toBe('Personal care')
  })
  it('finds and merges duplicates', () => {
    const a = newNote({ title: 'Groceries', body: 'milk eggs bread', updatedAt: 2 })
    const b = newNote({ title: 'groceries!', body: 'bread, milk, eggs', updatedAt: 1 })
    const c = newNote({ title: 'Other', body: 'completely different' })
    const g = findDuplicates([a, b, c])
    expect(g).toHaveLength(1)
    expect(g[0].primary.id).toBe(a.id)
    const list = newNote({ noteType: 'CHECKLIST', checklist: [newChecklistItem('milk')] })
    const merged = mergeNotes(list, [newNote({ body: '- [x] bread\nmilk' })])
    expect(merged.checklist.map((i) => i.text)).toEqual(['milk', 'bread'])
    expect(merged.checklist[1].isChecked).toBe(true)
  })
  it('renames note links and detects a link being typed', () => {
    expect(renameLinks('see [[Old  title]] and [[x]]', 'old title', 'New')).toBe('see [[New]] and [[x]]')
    expect(activeLinkQuery('go to [[Gro', 11)).toEqual({ start: 6, query: 'Gro' })
    expect(activeLinkQuery('done [[a]] ', 11)).toBeNull()
  })
  it('prevents duplicate and self note links across body and checklist', () => {
    const note = newNote({
      id: 'plan',
      title: 'Weekend plan',
      body: 'See [[Grocery  List]] before shopping.',
      checklist: [newChecklistItem('Bring [[Packing List]]')],
    })
    expect(hasNoteLink(note.body, 'grocery list')).toBe(true)
    expect(hasNoteLink(note.body, '  GROCERY   LIST  ')).toBe(true)
    expect(hasNoteLink(note.body, 'Hardware')).toBe(false)
    expect(hasNoteLink(note.body, '   ')).toBe(false)

    expect([...linkedTitleKeys(note)].sort()).toEqual(['grocery list', 'packing list'])

    expect(noteAlreadyLinks(note, 'GROCERY LIST')).toBe(true)
    expect(noteAlreadyLinks(note, 'packing  list')).toBe(true)
    expect(noteAlreadyLinks(note, 'weekend   plan')).toBe(true)
    expect(noteAlreadyLinks(note, '   ')).toBe(true)
    expect(noteAlreadyLinks(note, 'Goa hotel')).toBe(false)

    expect(appendLinkIfMissing(note, 'grocery list', 'Related: ')).toBeNull()
    expect(appendLinkIfMissing(note, 'Packing List', 'Related: ')).toBeNull()
    expect(appendLinkIfMissing(note, 'Weekend plan', 'Related: ')).toBeNull()
    expect(appendLinkIfMissing(note, '', 'Related: ')).toBeNull()
    expect(appendLinkIfMissing(note, '  Goa hotel  ', 'Related: ')).toBe(
      'See [[Grocery  List]] before shopping.\n\nRelated: [[Goa hotel]]',
    )
    expect(appendLinkIfMissing(newNote({ title: 'Empty' }), 'Goa hotel', 'Related: ')).toBe('Related: [[Goa hotel]]')

    const all = [
      note,
      newNote({ id: 'g', title: 'Grocery List', updatedAt: 300 }),
      newNote({ id: 'h', title: 'Goa hotel', updatedAt: 200 }),
      newNote({ id: 'd', title: 'Garden notes', updatedAt: 100 }),
    ]
    const excluded = new Set([...linkedTitleKeys(note), normalizeTitle(note.title)])
    expect(linkSuggestions('g', all, 'plan', 6, excluded).map((n) => n.id)).toEqual(['h', 'd'])
    expect(linkSuggestions('grocery', all, 'plan', 6, excluded)).toEqual([])

    const messy = newNote({ id: 'plan', title: 'Weekend plan', body: '[[Goa hotel]] and [[goa  hotel]] and [[Weekend plan]]' })
    expect(outgoingLinks(messy, all).map((l) => l.target)).toEqual(['Goa hotel'])
  })
  it('understands natural dates', () => {
    const now = new Date(2026, 11, 18, 10, 0).getTime() // Fri 10:00
    const t = parseSmartDate('call mom tomorrow 6pm', now)!
    expect(new Date(t.triggerAtMillis).getDate()).toBe(19)
    expect(new Date(t.triggerAtMillis).getHours()).toBe(18)
    expect(t.phrase).toBe('tomorrow 6pm')
    expect(parseSmartDate('in 20 minutes', now)!.triggerAtMillis).toBe(now + 20 * 60000)
    expect(parseSmartDate('sat with friends', now)).toBeNull()
    const d = new Date(parseSmartDate('renew passport dec 24', now)!.triggerAtMillis)
    expect([d.getMonth(), d.getDate()]).toEqual([11, 24])
  })
  it('diffs lines', () => {
    expect(diffLines('a\nb', 'a\nc').map((l) => l.kind)).toEqual(['SAME', 'REMOVED', 'ADDED'])
  })
})
