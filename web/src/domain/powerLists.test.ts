import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import {
  effectiveColor, folderMatches, gmailDraft, htmlToText, kanbanColumn, kanbanMove, listTotals, messengerText, money, newSmartFolder,
  nextIndent, packingList, parseLineItem, splitSpokenList, toggleItem, toggleWithChildren, trashPlan, weekEntries, weekStart, DAY,
} from './powerLists'

const at = (y: number, m: number, d: number, h = 12, min = 0) => new Date(y, m - 1, d, h, min).getTime()

describe('sub-checklists', () => {
  const indents = [0, 1, 1, 2, 0]
  it('ticking a parent ticks its children', () => {
    expect(toggleWithChildren(indents, [false, false, false, false, false], 0)).toEqual([true, true, true, true, false])
  })
  it('ticking the last open child ticks the parent', () => {
    expect(toggleWithChildren(indents, [false, true, false, true, false], 2)).toEqual([true, true, true, true, false])
  })
  it('unticking a child unticks its parents', () => {
    expect(toggleWithChildren(indents, [true, true, true, true, false], 3)).toEqual([false, true, false, false, false])
  })
  it('works on note items', () => {
    const items = [newChecklistItem('Trip', { sortOrder: 0 }), newChecklistItem('Passport', { sortOrder: 1, indentLevel: 1 })]
    expect(toggleItem(items, items[0].id).map((c) => c.isChecked)).toEqual([true, true])
  })
  it('indents at most one level below the item above', () => {
    expect(nextIndent([0, 0], 1, true)).toBe(1)
    expect(nextIndent([0, 1], 1, true)).toBe(1)
    expect(nextIndent([0], 0, true)).toBe(0)
    expect(nextIndent([0, 2], 1, false)).toBe(1)
  })
})

describe('price and quantity', () => {
  it('reads quantity and price', () => {
    expect(parseLineItem('2 x Milk @ 1.20')).toEqual({ quantity: 2, name: 'Milk', unitPrice: 1.2, currency: '' })
    expect(parseLineItem('Eggs ₹60')).toEqual({ quantity: 1, name: 'Eggs', unitPrice: 60, currency: '₹' })
    expect(parseLineItem('Bread x3 - $2.50')).toEqual({ quantity: 3, name: 'Bread', unitPrice: 2.5, currency: '$' })
    expect(parseLineItem('3 apples 40₹')).toEqual({ quantity: 3, name: 'apples', unitPrice: 40, currency: '₹' })
    expect(parseLineItem('Rice Rs. 120')).toEqual({ quantity: 1, name: 'Rice', unitPrice: 120, currency: '₹' })
    expect(parseLineItem('3 eggs')).toEqual({ quantity: 1, name: '3 eggs', unitPrice: null, currency: '' })
  })
  it('totals remaining and in the cart', () => {
    const t = listTotals([{ text: '2 x Milk @ $1.20', isChecked: true }, { text: 'Eggs $3', isChecked: false }, { text: 'Salt', isChecked: false }])
    expect(t).toEqual({ total: 5.4, remaining: 3, inCart: 2.4, pricedItems: 2, currency: '$' })
    expect(listTotals([{ text: 'Salt', isChecked: false }])).toBeNull()
    expect(money(5.4, '$')).toBe('$5.40')
    expect(money(12, '₹')).toBe('₹12')
  })
})

describe('voice to checklist', () => {
  it('splits a spoken list', () => {
    expect(splitSpokenList('milk, eggs and bread')).toEqual(['Milk', 'Eggs', 'Bread'])
    expect(splitSpokenList('add apples comma bananas then oranges.')).toEqual(['Apples', 'Bananas', 'Oranges'])
    expect(splitSpokenList('  ')).toEqual([])
  })
})

describe('packing list', () => {
  it('scales with trip length and weather', () => {
    const short = packingList(3, new Set(['HOT']), new Set(['BEACH']))
    expect(short.map((i) => i.text)).toContain('Underwear x 4')
    expect(short.map((i) => i.text)).toContain('Swimsuit')
    expect(short.map((i) => i.text)).toContain('Sunscreen')
    const long = packingList(14, new Set(['COLD']), new Set())
    expect(long.map((i) => i.text)).toContain('Underwear x 8')
    expect(long.map((i) => i.text)).toContain('Laundry bag')
    expect(long.map((i) => i.text)).toContain('Warm coat')
  })
})

describe('smart folders', () => {
  const closure = (id: string) => new Set(id === 'bills' ? ['bills', 'bills-power'] : [id])
  it('matches every rule', () => {
    const f = newSmartFolder({ name: 'Bills due', tagIds: ['bills'], hasReminder: true })
    expect(folderMatches(f, newNote({ tagIds: ['bills-power'], reminderTimeMillis: 5 }), closure)).toBe(true)
    expect(folderMatches(f, newNote({ tagIds: ['bills-power'] }), closure)).toBe(false)
    expect(folderMatches(f, newNote({ tagIds: ['other'], reminderTimeMillis: 5 }), closure)).toBe(false)
    expect(folderMatches(f, newNote({ tagIds: ['bills'], reminderTimeMillis: 5, isTrashed: true }), closure)).toBe(false)
  })
  it('matches words and open items', () => {
    const f = newSmartFolder({ name: 'Open groceries', text: 'grocery', hasOpenItems: true })
    expect(folderMatches(f, newNote({ title: 'Grocery run', checklist: [newChecklistItem('Milk')] }), closure)).toBe(true)
    expect(folderMatches(f, newNote({ title: 'Grocery run', checklist: [newChecklistItem('Milk', { isChecked: true })] }), closure)).toBe(false)
  })
})

describe('color rules', () => {
  const rules = [
    { id: '1', kind: 'TEXT' as const, value: 'urgent', colorKey: 'CORAL' },
    { id: '2', kind: 'MENTION' as const, value: 'Shehnaz', colorKey: 'PURPLE' },
    { id: '3', kind: 'TAG' as const, value: 't1', colorKey: 'GREEN' },
  ]
  it('colors default notes by the first rule', () => {
    expect(effectiveColor(newNote({ body: 'This is URGENT!' }), rules)).toBe('CORAL')
    expect(effectiveColor(newNote({ body: 'not urgently' }), rules)).toBe('DEFAULT')
    expect(effectiveColor(newNote({ body: 'call @shehnaz' }), rules)).toBe('PURPLE')
    expect(effectiveColor(newNote({ tagIds: ['t1'] }), rules)).toBe('GREEN')
    expect(effectiveColor(newNote({ body: 'urgent', colorKey: 'BLUE' }), rules)).toBe('BLUE')
  })
})

describe('kanban', () => {
  it('places notes by progress', () => {
    expect(kanbanColumn([false, false])).toBe('TODO')
    expect(kanbanColumn([true, false])).toBe('DOING')
    expect(kanbanColumn([true, true])).toBe('DONE')
    expect(kanbanColumn([])).toBe('TODO')
  })
  it('moves notes by ticking', () => {
    expect(kanbanMove([false, false], 'DONE')).toEqual([true, true])
    expect(kanbanMove([true, true], 'TODO')).toEqual([false, false])
    expect(kanbanMove([false, false], 'DOING')).toEqual([true, false])
    expect(kanbanMove([true, true], 'DOING')).toEqual([true, false])
    expect(kanbanColumn(kanbanMove([false, false, false], 'DOING'))).toBe('DOING')
  })
})

describe('week view', () => {
  it('starts on Monday', () => {
    expect(weekStart(at(2026, 12, 19))).toBe(at(2026, 12, 14, 0))
    expect(weekStart(at(2026, 12, 14, 0))).toBe(at(2026, 12, 14, 0))
    expect(weekStart(at(2026, 12, 20, 23))).toBe(at(2026, 12, 14, 0))
    expect(weekStart(at(2026, 12, 19), 1)).toBe(at(2026, 12, 21, 0))
  })
  it('collects reminders and dated items', () => {
    const w = weekStart(at(2026, 12, 19))
    const notes = [
      newNote({ title: 'Dentist', reminderTimeMillis: at(2026, 12, 16, 10) }),
      newNote({ title: 'Later', reminderTimeMillis: at(2026, 12, 29, 10) }),
      newNote({ title: 'Jobs', noteType: 'CHECKLIST', checklist: [newChecklistItem('Pay rent on friday'), newChecklistItem('Buy milk'), newChecklistItem('call at 5')] }),
    ]
    const e = weekEntries(notes, w)
    expect(e.map((x) => x.text)).toEqual(['Dentist', 'Pay rent on friday'])
    expect(new Date(e[1].at).getDay()).toBe(5)
  })
})

describe('trash auto-empty', () => {
  it('warns first and deletes a day after the warning', () => {
    const now = 100 * DAY
    const trashed = new Map([['old', now - 31 * DAY], ['nearly', now - 29.5 * DAY], ['new', now - DAY]])
    expect(trashPlan(trashed, 30, {}, now)).toEqual({ toWarn: ['old', 'nearly'], toDelete: [] })
    expect(trashPlan(trashed, 30, { old: now - 2 * DAY, nearly: now - 2 * DAY }, now)).toEqual({ toWarn: [], toDelete: ['old'] })
    expect(trashPlan(trashed, 30, { old: now - 1000 }, now).toDelete).toEqual([])
    expect(trashPlan(trashed, 0, {}, now)).toEqual({ toWarn: [], toDelete: [] })
  })
})

describe('messenger text', () => {
  it('formats a list', () => {
    const n = newNote({ title: 'Groceries', checklist: [newChecklistItem('Milk', { sortOrder: 0 }), newChecklistItem('Eggs', { sortOrder: 1, isChecked: true, indentLevel: 1 })] })
    expect(messengerText(n)).toBe('Groceries\n\n⬜ Milk\n    ✅ Eggs')
    expect(messengerText(n, false)).toBe('Groceries\n\n⬜ Milk')
  })
})

describe('gmail label import', () => {
  it('builds a note from a message', () => {
    const d = gmailDraft('m1', 't1', 'Flight to Goa', '"Air India" <no-reply@air.example>', 'Fri, 18 Dec 2026', 'Your PNR is X1\n\n\n\nThanks')
    expect(d).toEqual({
      fingerprint: 'gmail-label:m1', title: 'Flight to Goa', body: 'From: Air India\nDate: Fri, 18 Dec 2026\n\nYour PNR is X1\n\nThanks',
      sourceUrl: 'https://mail.google.com/mail/u/0/#all/t1', sourceLabel: 'Gmail: Flight to Goa',
    })
    expect(htmlToText('<p>Hello&nbsp;<b>there</b></p><style>x{}</style><div>Bye &amp; thanks</div>')).toBe('Hello there\nBye & thanks')
  })
})
