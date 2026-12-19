import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import {
  carryOverItems, dailyKey, dailyTitle, dateRangeStart, findTodaysDaily, parsePastedChecklist, previousDaily,
  rankForSwitcher, readAloudChunks, snoozeOptions, speakableText,
} from './timeSavers'

const at = (y: number, m: number, d: number, h = 12, min = 0) => new Date(y, m - 1, d, h, min).getTime()

describe('date ranges', () => {
  const now = at(2026, 12, 19, 15, 30)
  it('starts at local midnight', () => {
    expect(dateRangeStart('any', now)).toBeNull()
    expect(dateRangeStart('today', now)).toBe(at(2026, 12, 19, 0))
    expect(dateRangeStart('week', now)).toBe(at(2026, 12, 13, 0))
    expect(dateRangeStart('days30', now)).toBe(at(2026, 11, 20, 0))
    expect(dateRangeStart('month', now)).toBe(at(2026, 12, 1, 0))
    expect(dateRangeStart('year', now)).toBe(at(2026, 1, 1, 0))
  })
})

describe('quick switcher', () => {
  const now = at(2026, 12, 19)
  const notes = [
    newNote({ title: 'Groceries', body: 'milk eggs', updatedAt: 1 }),
    newNote({ title: 'Grocery receipts', updatedAt: 2 }),
    newNote({ title: 'Packing list', body: 'passport and charger', updatedAt: 3 }),
    newNote({ title: 'Old groceries', isTrashed: true, updatedAt: 9 }),
    newNote({ title: 'Bank', body: 'secret groceries', isLocked: true, updatedAt: 0 }),
  ]
  it('puts title prefix matches first and skips Trash', () => {
    const hits = rankForSwitcher(notes, 'groc', now).map((h) => h.note.title)
    expect(hits).toEqual(['Grocery receipts', 'Groceries'])
  })
  it('needs every word, from title or text', () => {
    expect(rankForSwitcher(notes, 'packing passport', now).map((h) => h.note.title)).toEqual(['Packing list'])
    expect(rankForSwitcher(notes, 'packing milk', now)).toHaveLength(0)
  })
  it('matches letters in order in the title', () => {
    expect(rankForSwitcher(notes, 'pkl', now).map((h) => h.note.title)).toEqual(['Packing list'])
  })
  it('does not search the text of private notes', () => {
    expect(rankForSwitcher(notes, 'secret', now)).toHaveLength(0)
  })
  it('lists recent notes when empty', () => {
    expect(rankForSwitcher(notes, '', now)[0].note.title).toBe('Packing list')
  })
})

describe('paste to checklist', () => {
  it('leaves a single line alone', () => {
    expect(parsePastedChecklist('just milk')).toBeNull()
  })
  it('splits lines and strips bullets, numbers and boxes', () => {
    expect(parsePastedChecklist('- milk\n* eggs\n\n1. bread\n2) jam\n• tea\n- [x] coffee\n- [ ] sugar\n☑ rice\n☐ dal')).toEqual([
      { text: 'milk', checked: false, indent: 0 },
      { text: 'eggs', checked: false, indent: 0 },
      { text: 'bread', checked: false, indent: 0 },
      { text: 'jam', checked: false, indent: 0 },
      { text: 'tea', checked: false, indent: 0 },
      { text: 'coffee', checked: true, indent: 0 },
      { text: 'sugar', checked: false, indent: 0 },
      { text: 'rice', checked: true, indent: 0 },
      { text: 'dal', checked: false, indent: 0 },
    ])
  })
  it('keeps indents and drops WhatsApp prefixes', () => {
    expect(parsePastedChecklist('[19/12/2026, 10:04] Shehnaz: onions\n  - red\n\t\t- small\r\n[19/12/26, 10:05 pm] Shehnaz: garlic')).toEqual([
      { text: 'onions', checked: false, indent: 0 },
      { text: 'red', checked: false, indent: 1 },
      { text: 'small', checked: false, indent: 2 },
      { text: 'garlic', checked: false, indent: 0 },
    ])
  })
})

describe('daily note', () => {
  const now = at(2026, 12, 19, 8)
  it('names and keys the day', () => {
    expect(dailyKey(now)).toBe('daily:2026-12-19')
    expect(dailyTitle(now)).toBe('Daily · Sat, 19 Dec 2026')
  })
  it("carries over the latest earlier day's unticked items", () => {
    const older = newNote({ sourceFingerprint: 'daily:2026-12-10', noteType: 'CHECKLIST', checklist: [newChecklistItem('ancient')] })
    const prev = newNote({
      sourceFingerprint: 'daily:2026-12-18', noteType: 'CHECKLIST',
      checklist: [newChecklistItem('call bank', { sortOrder: 1 }), newChecklistItem('done thing', { isChecked: true }), newChecklistItem('pay rent', { sortOrder: 2, indentLevel: 1 })],
    })
    const today = newNote({ sourceFingerprint: 'daily:2026-12-19' })
    const notes = [older, prev, today]
    expect(findTodaysDaily(notes, now)?.id).toBe(today.id)
    expect(previousDaily(notes, now)?.id).toBe(prev.id)
    const items = carryOverItems(prev)
    expect(items.map((i) => [i.text, i.indentLevel, i.isChecked])).toEqual([['call bank', 0, false], ['pay rent', 1, false]])
    expect(items[0].id).not.toBe(prev.checklist[0].id)
  })
  it('ignores a daily note in Trash', () => {
    expect(findTodaysDaily([newNote({ sourceFingerprint: 'daily:2026-12-19', isTrashed: true })], now)).toBeNull()
  })
})

describe('snooze', () => {
  it('offers this evening only before 5 pm', () => {
    expect(snoozeOptions(at(2026, 12, 19, 10)).map((o) => o.id)).toEqual(['1h', 'evening', 'tomorrow'])
    expect(snoozeOptions(at(2026, 12, 19, 17, 30)).map((o) => o.id)).toEqual(['1h', 'tomorrow'])
    const [h, e, t] = snoozeOptions(at(2026, 12, 19, 10))
    expect(h.at).toBe(at(2026, 12, 19, 11))
    expect(e.at).toBe(at(2026, 12, 19, 18))
    expect(t.at).toBe(at(2026, 12, 20, 9))
  })
})

describe('read aloud', () => {
  it('drops Markdown syntax', () => {
    expect(speakableText('## Plan\n**Bold** and [[Other note]] and [site](https://x.y)\n- one\n> quote\nsee https://a.b/c')).toBe('Plan\nBold and Other note and site\none\nquote\nsee link')
  })
  it('reads the title, text and list', () => {
    const n = newNote({
      title: 'Trip', body: 'Pack light.', noteType: 'CHECKLIST',
      checklist: [newChecklistItem('passport', { sortOrder: 0 }), newChecklistItem('tickets', { sortOrder: 1, isChecked: true })],
    })
    expect(readAloudChunks(n)).toEqual(['Trip', 'Pack light.', '1 item to do.', 'passport', '1 item done.', 'tickets'])
  })
  it('splits long text at sentence ends', () => {
    const body = Array.from({ length: 20 }, (_, i) => `Sentence number ${i} is here.`).join(' ')
    const chunks = readAloudChunks(newNote({ body }), 100)
    expect(chunks.length).toBeGreaterThan(5)
    expect(chunks.every((c) => c.length <= 100)).toBe(true)
    expect(chunks.join(' ')).toBe(body)
  })
})
