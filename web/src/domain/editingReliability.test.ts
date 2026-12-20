import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import { autoCapitalize, blankTable, countInNote, findMatches, findTables, insertCodeBlock, insertTable, outline, recentNotes, replaceAllIn, replaceInNote, replaceTable, tableToMarkdown, togglePinInTag } from './editing'
import { backupsToPrune, isConflict, mergeText, noteSyncState, parseConflict, resolveConflict, sideBySide, snapshotOf, webDeviceName } from './reliability'
import { agendaBody, morningBriefing, parseItem, refreshAgendaBody, sheetTable, toCsv } from './integrations'
import { mergeBundle, noteToDto } from '../sync/bundle'

describe('find and replace', () => {
  it('finds case-insensitively and by whole word', () => {
    expect(findMatches('Cat cat concat', 'cat')).toHaveLength(3)
    expect(findMatches('Cat cat concat', 'cat', { wholeWord: true })).toHaveLength(2)
    expect(findMatches('Cat cat concat', 'cat', { caseSensitive: true, wholeWord: true })).toHaveLength(1)
  })
  it('replaces literally, even with regex characters', () => {
    expect(replaceAllIn('a.b a.b', 'a.b', '$1')).toEqual({ text: '$1 $1', count: 2 })
  })
  it('replaces in title, text and list items', () => {
    const n = newNote({ title: 'Milk run', body: 'buy milk', noteType: 'CHECKLIST', checklist: [newChecklistItem('Milk 2l')] })
    expect(countInNote(n, 'milk')).toBe(3)
    const r = replaceInNote(n, 'milk', 'oat milk')
    expect(r.count).toBe(3)
    expect(r.note.checklist[0].text).toBe('oat milk 2l')
  })
})

describe('tables', () => {
  const body = 'Intro\n\n| Item | Cost |\n| --- | --- |\n| Rent | 900 |\n| Food | 300 |\n\nAfter'
  it('finds a table and its rows', () => {
    const [t] = findTables(body)
    expect(t.rows).toEqual([['Item', 'Cost'], ['Rent', '900'], ['Food', '300']])
    expect(t.startLine).toBe(2)
    expect(t.endLine).toBe(5)
  })
  it('round-trips edits and escapes pipes', () => {
    const [t] = findTables(body)
    const next = replaceTable(body, t, [['Item', 'Cost'], ['Rent | flat', '950']])
    expect(findTables(next)[0].rows[1]).toEqual(['Rent | flat', '950'])
    expect(next.endsWith('\n\nAfter')).toBe(true)
  })
  it('inserts a blank table on its own lines', () => {
    const r = insertTable('Hello', 5, blankTable(2, 3))
    expect(r.body.startsWith('Hello\n\n| Column 1')).toBe(true)
    expect(findTables(r.body)[0].rows).toHaveLength(3)
    expect(tableToMarkdown([['a']])).toBe('| a   |\n| --- |')
  })
})

describe('code blocks, outline, capitals', () => {
  it('wraps the selection in a fence', () => {
    const r = insertCodeBlock('run npm test now', 4, 12)
    expect(r.body).toBe('run \n```\nnpm test\n```\n now')
  })
  it('lists headings outside code', () => {
    const o = outline('# Trip\ntext\n```\n# not a heading\n```\n## Day 1 ##\n### **Hotel**')
    expect(o.map((x) => [x.level, x.text, x.line])).toEqual([[1, 'Trip', 0], [2, 'Day 1', 5], [3, 'Hotel', 6]])
  })
  it('capitalises the first letter of a sentence', () => {
    expect(autoCapitalize('', 'h')).toBe('H')
    expect(autoCapitalize('Done. ', 'Done. n')).toBe('Done. N')
    expect(autoCapitalize('e.g. ', 'e.g. x')).toBe('e.g. x')
    expect(autoCapitalize('Hello ', 'Hello w')).toBe('Hello w')
  })
})

describe('recent notes and tag pins', () => {
  it('orders by last opened or edited', () => {
    const a = newNote({ updatedAt: 10, lastOpenedAt: 50 })
    const b = newNote({ updatedAt: 40, lastOpenedAt: 0 })
    const c = newNote({ updatedAt: 90, isTrashed: true })
    expect(recentNotes([a, b, c]).map((n) => n.id)).toEqual([a.id, b.id])
  })
  it('toggles a pin in one tag', () => {
    const n = newNote({ pinnedInTags: ['x'] })
    expect(togglePinInTag(n, 'y')).toEqual(['x', 'y'])
    expect(togglePinInTag(n, 'x')).toEqual([])
  })
})

describe('sync conflicts', () => {
  const mine = newNote({ id: 'n', title: 'List', body: 'eggs', updatedAt: 200, dirty: true, lastEditedBy: 'Web (Chrome on Windows)' })
  const theirs = newNote({ id: 'n', title: 'List', body: 'bread', updatedAt: 300, lastEditedBy: 'Pixel 8' })
  it('detects edits on both sides since the last sync', () => {
    expect(isConflict(mine, theirs, 100)).toBe(true)
    expect(isConflict({ ...mine, dirty: false }, theirs, 100)).toBe(false)
    expect(isConflict(mine, { ...theirs, body: 'eggs' }, 100)).toBe(false)
    expect(isConflict(mine, theirs, 350)).toBe(false)
  })
  it('keeps the newer copy and the other as the conflict, in a merge', () => {
    const m = mergeBundle({ notes: [mine], tags: [], tombstones: [], lastSyncedAt: 100, device: 'Web' }, { schemaVersion: 2, notes: [noteToDto(theirs)] }, 1000)
    expect(m.conflicts).toEqual(['n'])
    const n = m.upserted[0]
    expect(n.body).toBe('bread')
    expect(n.updatedAt).toBe(301)
    expect(parseConflict(n.conflict)!.body).toBe('eggs')
    expect(parseConflict(n.conflict)!.device).toBe('Web')
  })
  it('a conflict travels in the bundle and clears when resolved elsewhere', () => {
    const withConflict = { ...theirs, conflict: JSON.stringify(snapshotOf(mine, 'Web')) }
    const dto = noteToDto(withConflict)
    expect(dto.conflict).toContain('eggs')
    const m = mergeBundle({ notes: [withConflict], tags: [], tombstones: [] }, { schemaVersion: 2, notes: [{ ...dto, conflict: undefined, updatedAt: 400 }] })
    expect(m.upserted[0].conflict).toBeNull()
  })
  it('resolves four ways', () => {
    const cur = newNote({ title: 'T', body: 'a\n\nshared', noteType: 'CHECKLIST', checklist: [newChecklistItem('x')], conflict: 'x' })
    const other = { title: 'T', body: 'shared\n\nb', noteType: 'CHECKLIST' as const, checklist: [{ text: 'x', isChecked: false, indentLevel: 0 }, { text: 'y', isChecked: true, indentLevel: 0 }], updatedAt: 1, device: 'Pixel' }
    expect(resolveConflict(cur, other, 'mine').note.conflict).toBeNull()
    expect(resolveConflict(cur, other, 'theirs').note.body).toBe('shared\n\nb')
    const merged = resolveConflict(cur, other, 'merge').note
    expect(merged.body).toBe('a\n\nshared\n\nb')
    expect(merged.checklist.map((c) => c.text)).toEqual(['x', 'y'])
    expect(resolveConflict(cur, other, 'both').copy!.title).toBe('T (Pixel)')
    expect(mergeText('abc', 'abc')).toBe('abc')
  })
  it('lines up two versions side by side', () => {
    const rows = sideBySide('a\nb\nc', 'a\nc\nd')
    expect(rows).toEqual([
      { left: 'a', right: 'a', same: true }, { left: 'b', right: null, same: false },
      { left: 'c', right: 'c', same: true }, { left: null, right: 'd', same: false },
    ])
  })
})

describe('sync state, device names and backups', () => {
  it('per note', () => {
    const n = newNote({ dirty: true })
    expect(noteSyncState(n, { connected: false, failed: false })).toBe('off')
    expect(noteSyncState(n, { connected: true, failed: false })).toBe('pending')
    expect(noteSyncState(n, { connected: true, failed: true })).toBe('failed')
    expect(noteSyncState({ ...n, dirty: false }, { connected: true, failed: true })).toBe('synced')
  })
  it('names the browser', () => {
    expect(webDeviceName('Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36')).toBe('Web (Chrome on Windows)')
    expect(webDeviceName('Mozilla/5.0 (X11; CrOS x86_64) AppleWebKit Chrome/131 Safari/537')).toBe('Web (Chrome on ChromeOS)')
  })
  it('keeps the newest 8 backups', () => {
    const files = Array.from({ length: 10 }, (_, i) => ({ name: `MyKeep backup 2026-01-${String(i + 1).padStart(2, '0')} 0900.json` }))
    expect(backupsToPrune([...files, { name: 'other.json' }]).map((f) => f.name)).toEqual([files[1].name, files[0].name])
  })
})

describe('integrations', () => {
  it('reads quantity, unit and price from list items', () => {
    expect(parseItem('2 kg rice ₹120')).toEqual({ item: 'rice', quantity: 2, unit: 'kg', price: 120, done: false })
    expect(parseItem('Milk x3 - $4.50')).toEqual({ item: 'Milk', quantity: 3, unit: '', price: 4.5, done: false })
    expect(parseItem('Bread')).toEqual({ item: 'Bread', quantity: null, unit: '', price: null, done: false })
    expect(parseItem('Eggs 12')).toMatchObject({ item: 'Eggs', quantity: 12 })
  })
  it('makes a sheet with totals and valid CSV', () => {
    const n = newNote({ noteType: 'CHECKLIST', checklist: [newChecklistItem('2 kg rice ₹120', { sortOrder: 0 }), newChecklistItem('Soap, large', { isChecked: true, sortOrder: 1 })] })
    const t = sheetTable(n)
    expect(t[0]).toEqual(['Item', 'Quantity', 'Unit', 'Price', 'Line total', 'Done'])
    expect(t[t.length - 1][4]).toBe('=SUM(E2:E3)')
    expect(toCsv(t)).toContain('"Soap, large"')
  })
  it('builds and refreshes an agenda', () => {
    const d = new Date(2026, 11, 19, 9, 0).getTime()
    const body = agendaBody([{ id: '1', title: 'Standup', start: d, end: d + 900_000, allDay: false }, { id: '2', title: 'Holiday', start: d, end: d, allDay: true }])
    expect(body.indexOf('Holiday')).toBeLessThan(body.indexOf('Standup'))
    const r = refreshAgendaBody(body.replace('- \n', '- said hi\n'), [{ id: '3', title: 'Lunch', start: d + 3e6, end: d + 4e6, allDay: false }, { id: '1', title: 'Standup', start: d, end: d, allDay: false }])
    expect(r.added).toBe(1)
    expect(r.body).toContain('Lunch')
  })
  it('reads out today', () => {
    const now = new Date(2026, 11, 19, 7, 0).getTime()
    const notes = [
      newNote({ title: 'Call mum', reminderTimeMillis: now + 3_600_000 }),
      newNote({ noteType: 'CHECKLIST', sourceFingerprint: 'daily:2026-12-19', checklist: [newChecklistItem('Gym'), newChecklistItem('Done thing', { isChecked: true })] }),
    ]
    const text = morningBriefing(notes, now)
    expect(text).toContain('1 reminder today')
    expect(text).toContain('Call mum')
    expect(text).toContain("today's checklist: Gym.")
  })
})

describe('backup health check', () => {
  it('is due monthly once a backup exists', async () => {
    const r = await import('./reliability')
    expect(r.isVerifyDue(null, null)).toBe(false)
    expect(r.isVerifyDue(null, 5)).toBe(true)
    expect(r.isVerifyDue(1_000, 5, 1_000 + r.VERIFY_EVERY_MS - 1)).toBe(false)
    expect(r.isVerifyDue(1_000, 5, 1_000 + r.VERIFY_EVERY_MS)).toBe(true)
  })
  it('judges a test restore', async () => {
    const { backupVerdict } = await import('./reliability')
    expect(backupVerdict({ notes: 12, tags: 3, lockedNotes: 0, hasVault: false, exportedAt: 0 }, 12).ok).toBe(true)
    expect(backupVerdict({ notes: 0, tags: 0, lockedNotes: 0, hasVault: false, exportedAt: 0 }, 4).ok).toBe(false)
    expect(backupVerdict({ notes: 4, tags: 0, lockedNotes: 2, hasVault: false, exportedAt: 0 }, 4).message).toContain('no vault key')
    expect(backupVerdict({ notes: 4, tags: 0, lockedNotes: 0, hasVault: false, exportedAt: 0 }, 40).ok).toBe(false)
  })
  it('test-restores a real backup without saving', async () => {
    const { buildBundle, testRestore } = await import('../sync/bundle')
    const { newNote } = await import('../model')
    const a = { ...newNote(), title: 'A' }
    const b = { ...newNote(), title: 'B', isTrashed: true }
    const json = JSON.stringify(buildBundle([a, b], [], null, []))
    const st = testRestore(json)
    expect(st.notes).toBe(1)
    expect(() => testRestore('{"hello":1}')).toThrow()
  })
})
