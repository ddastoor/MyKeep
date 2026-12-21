import { beforeEach, describe, expect, it } from 'vitest'
import { DEFAULT_TAG_COLOR, newChecklistItem, newNote, type Tag } from '../model'
import { applySlash, matchSlash } from './capture'
import {
  BUILT_IN_SNIPPETS,
  buildQuickPeek,
  decodeSnippets,
  deleteSnippet,
  encodeSnippets,
  extractLineAmounts,
  filterSnippets,
  formatMoney,
  normalizeCurrency,
  normalizeTrigger,
  summarizeSpending,
  upsertSnippet,
} from './knowledgeTools'
import * as snippetStore from '../snippetStore'

describe('Quick-Peek linked notes', () => {
  it('truncates long body & checklist and resolves tags while strictly masking private notes', () => {
    const tag: Tag = { id: 't1', name: 'Project', parentId: null, colorHex: DEFAULT_TAG_COLOR, createdAt: 1 }
    const note = newNote({
      id: 'n1',
      title: 'Roadmap',
      body: 'A'.repeat(700),
      noteType: 'CHECKLIST',
      tagIds: ['t1'],
      checklist: Array.from({ length: 15 }, (_, i) => newChecklistItem(`Task ${i + 1}`, { isChecked: i % 2 === 1, sortOrder: i })),
      attachments: [{ id: 'a1', type: 'IMAGE', caption: 'pic', mimeType: 'image/png', durationMs: 0, createdAt: 1, transcript: '' }],
    })
    const peek = buildQuickPeek(note, [tag])
    expect(peek.isPrivate).toBe(false)
    expect(peek.title).toBe('Roadmap')
    expect(peek.bodyPreview.endsWith('…')).toBe(true)
    expect(peek.bodyPreview.length).toBe(601)
    expect(peek.checklistPreview).toHaveLength(12)
    expect(peek.totalChecklistCount).toBe(15)
    expect(peek.tagNames).toEqual(['Project'])
    expect(peek.attachmentCount).toBe(1)

    // Locked note masked
    const locked = buildQuickPeek({ ...note, id: 'n2', title: 'Secret PINs', body: 'ATM 9988', isLocked: true }, [tag])
    expect(locked.isPrivate).toBe(true)
    expect(locked.title).toBe('Locked note')
    expect(locked.bodyPreview).toBe('')
    expect(locked.checklistPreview).toEqual([])
    expect(locked.tagNames).toEqual([])
    expect(locked.attachmentCount).toBe(0)

    // Sensitive note masked
    const sensitive = buildQuickPeek({ ...note, id: 'n3', title: 'Tax IDs', body: 'PAN ABCDE1234F', sensitiveKey: 'salt|wrapped' }, [tag])
    expect(sensitive.isPrivate).toBe(true)
    expect(sensitive.title).toBe('Locked note')
    expect(sensitive.bodyPreview).toBe('')
  })
})

describe('Spending & receipt totals', () => {
  it('normalizes currencies, formats Indian/Western numbers, and extracts mixed amount formats', () => {
    expect(normalizeCurrency('Rs.')).toBe('₹')
    expect(normalizeCurrency('inr')).toBe('₹')
    expect(normalizeCurrency('USD')).toBe('$')
    expect(normalizeCurrency('aed')).toBe('AED')

    expect(formatMoney('₹', 125000.5)).toBe('₹1,25,000.50')
    expect(formatMoney('₹', 1234567)).toBe('₹12,34,567')
    expect(formatMoney('₹', 950)).toBe('₹950')
    expect(formatMoney('$', 1234.5)).toBe('$1,234.50')
    expect(formatMoney('AED', 450)).toBe('AED 450')

    expect(extractLineAmounts('- [ ] Groceries: Rs. 1,250.50', 'Fallback')).toEqual([
      { currency: '₹', amount: 1250.5, label: 'Groceries' },
    ])
    expect(extractLineAmounts('Hotel Dubai - 450 AED', 'Trip')).toEqual([
      { currency: 'AED', amount: 450, label: 'Hotel Dubai' },
    ])
    expect(extractLineAmounts('Call 9876543210 on 2026-12-21', 'Plain')).toEqual([])
    expect(extractLineAmounts('Free ₹0', 'Zero')).toEqual([])
  })

  it('rolls up multi-currency spending across periods & tags while excluding private/trashed notes', () => {
    const dt = (y: number, m: number, d: number) => new Date(y, m, d, 12, 0, 0).getTime()
    const now = dt(2026, 11, 20)
    const foodTag: Tag = { id: 't_food', name: 'Food', parentId: null, colorHex: DEFAULT_TAG_COLOR, createdAt: 1 }
    const travelTag: Tag = { id: 't_travel', name: 'Travel', parentId: null, colorHex: DEFAULT_TAG_COLOR, createdAt: 1 }

    const notes = [
      newNote({
        id: 'n_dec', title: 'Dec Receipts', body: '₹1,200 Dinner\nRs. 300.50 Coffee',
        checklist: [newChecklistItem('$25.00 Tip')], tagIds: ['t_food'], createdAt: dt(2026, 11, 15), updatedAt: dt(2026, 11, 15),
      }),
      // Archived receipt MUST be included
      newNote({
        id: 'n_nov', title: 'Dubai Trip', body: '450 AED Hotel', isArchived: true,
        tagIds: ['t_travel'], createdAt: dt(2026, 10, 25), updatedAt: dt(2026, 10, 25),
      }),
      newNote({
        id: 'n_old', title: '2025 Invoice', body: 'USD 100 Hosting',
        createdAt: dt(2025, 11, 5), updatedAt: dt(2025, 11, 5),
      }),
      // Excluded: trashed, locked, sensitive
      newNote({ id: 'n_trash', title: 'Deleted', body: '₹9,999 Mistake', isTrashed: true, tagIds: ['t_food'], createdAt: now, updatedAt: now }),
      newNote({ id: 'n_lock', title: 'Salary', body: '₹5,00,000 Secret', isLocked: true, createdAt: now, updatedAt: now }),
      newNote({ id: 'n_sens', title: 'Bank', body: '$50,000 Savings', sensitiveKey: 's|w', createdAt: now, updatedAt: now }),
    ]

    const all = summarizeSpending(notes, [foodTag, travelTag], 'all', null, now)
    expect(all.noteCount).toBe(3)
    expect(all.entries).toHaveLength(5)
    expect(all.byCurrency.find((c) => c.currency === '₹')?.formatted).toBe('₹1,500.50')
    expect(all.byCurrency.find((c) => c.currency === '$')?.formatted).toBe('$125')
    expect(all.byCurrency.find((c) => c.currency === 'AED')?.formatted).toBe('AED 450')
    expect(all.byMonth.map((m) => m.monthKey)).toEqual(['2026-12', '2026-11', '2025-12'])
    expect(all.byTag.map((t) => t.tagName)).toEqual(expect.arrayContaining(['Food', 'Travel', 'Untagged']))

    expect(summarizeSpending(notes, [foodTag, travelTag], 'this_month', null, now).noteCount).toBe(1)
    expect(summarizeSpending(notes, [foodTag, travelTag], 'last_30_days', null, now).noteCount).toBe(2)
    expect(summarizeSpending(notes, [foodTag, travelTag], 'this_year', null, now).noteCount).toBe(2)
    expect(summarizeSpending(notes, [foodTag, travelTag], 'all', 't_food', now).noteCount).toBe(1)
  })
})

describe('Reusable text snippets & /snippet slash command', () => {
  beforeEach(() => localStorage.clear())

  it('filters, upserts, deletes, serializes, and matches /snippet cleanly', () => {
    expect(BUILT_IN_SNIPPETS).toHaveLength(5)
    expect(normalizeTrigger('  Home_Addr!! ')).toBe('home_addr')

    const added = upsertSnippet(BUILT_IN_SNIPPETS, { id: 's_addr', title: 'Home address', trigger: '', body: '42 Paper St, Pune  ', category: 'Personal' })
    expect(added).toHaveLength(6)
    expect(added.find((s) => s.id === 's_addr')?.trigger).toBe('homeaddress')
    expect(filterSnippets(added, 'call')[0].id).toBe('snip_call')

    const updated = upsertSnippet(added, { id: 's_addr', title: 'Home address', trigger: 'addr', body: '99 Editorial Ln', category: 'Personal' })
    expect(updated).toHaveLength(6)
    expect(updated.find((s) => s.id === 's_addr')?.trigger).toBe('addr')
    expect(upsertSnippet(updated, { id: 's_bad', title: '  ', trigger: 'x', body: 'ok', category: 'Personal' })).toEqual(updated)

    expect(decodeSnippets(encodeSnippets(updated))).toEqual(updated)
    expect(decodeSnippets(null)).toEqual(BUILT_IN_SNIPPETS)
    expect(decodeSnippets('bad-json')).toEqual(BUILT_IN_SNIPPETS)
    expect(decodeSnippets('[]')).toEqual([])
    expect(deleteSnippet(updated, 's_addr')).toHaveLength(5)

    // Slash command contract
    expect(matchSlash('snip')[0].id).toBe('snippet')
    const res = applySlash('snippet', 'Hello /snip', 6, 11)
    expect(res).toEqual({ text: 'Hello ', cursor: 6, needsSnippet: true })

    // Device localStorage store round-trip
    expect(snippetStore.getSnippets()).toHaveLength(5)
    snippetStore.saveSnippet({ id: 's_local', title: 'Office', trigger: 'office', body: 'Floor 5', category: 'Work' })
    expect(snippetStore.getSnippets().some((s) => s.id === 's_local')).toBe(true)
    snippetStore.deleteSnippet('s_local')
    expect(snippetStore.getSnippets().some((s) => s.id === 's_local')).toBe(false)
  })
})
