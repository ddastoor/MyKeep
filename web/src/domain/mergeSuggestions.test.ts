import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote, type Attachment } from '../model'
import { combine, identifiers, suggest } from './mergeSuggestions'
import { deduplicateAttachments } from './contentHash'

describe('merge suggestions', () => {
  it('finds identifiers like Android does', () => {
    const ids = identifiers('Aadhaar 1234 5678 9123, PAN ABCDE1234F, mail Me@Example.com, hello1234x')
    expect([...ids.values()]).toEqual(['num:123456789123', 'pan:ABCDE1234F', 'mail:me@example.com'])
  })
  it('groups by identifier first, then title word, and suggests a set once', () => {
    const a = newNote({ id: 'a', title: 'Aadhaar card', body: '1234 5678 9123', createdAt: 1 })
    const b = newNote({ id: 'b', title: 'Aadhaar update', body: 'number 123456789123', createdAt: 2 })
    const c = newNote({ id: 'c', title: 'Passport renewal', createdAt: 3 })
    const d = newNote({ id: 'd', title: 'Passport photos', createdAt: 4 })
    const locked = newNote({ id: 'e', title: 'Passport scan', isLocked: true, createdAt: 5 })
    const s = suggest([a, b, c, d, locked], [])
    expect(s.map((x) => [x.kind, x.notes.map((n) => n.id)])).toEqual([
      ['IDENTIFIER', ['a', 'b']],
      ['TITLE_WORD', ['c', 'd']],
    ])
    expect(s[1].defaultTitle).toBe('Passport')
  })
  it('combines checklists into one list without repeats, and text into sections', () => {
    const l1 = newNote({ title: 'Shop', noteType: 'CHECKLIST', createdAt: 1, checklist: [newChecklistItem('Milk'), newChecklistItem('Eggs', { sortOrder: 1 })] })
    const l2 = newNote({ title: 'Shop 2', noteType: 'CHECKLIST', createdAt: 2, checklist: [newChecklistItem('milk'), newChecklistItem('Bread', { sortOrder: 1 })] })
    expect(combine([l2, l1], 'Shop').checklist.map((c) => c.text)).toEqual(['Milk', 'Eggs', 'Bread'])
    const t = combine([newNote({ title: 'PAN', body: 'ABCDE1234F', createdAt: 1 }), newNote({ title: 'Tax', body: 'filed', createdAt: 2 })], 'PAN')
    expect(t.body).toBe('ABCDE1234F\n\n**Tax**\nfiled')
  })
  it('deduplicates identical binary attachments and link previews on merge', async () => {
    const att = (id: string, type: Attachment['type'] = 'IMAGE', extra: Partial<Attachment> = {}): Attachment => ({
      id, type, caption: id, mimeType: type === 'IMAGE' ? 'image/jpeg' : '', durationMs: 0, createdAt: 1, transcript: '', ...extra,
    })
    const blobs = new Map<string, Blob>([
      ['a1', new Blob([new Uint8Array([1, 2, 3, 4])])],
      ['a2', new Blob([new Uint8Array([1, 2, 3, 4])])],
      ['a3', new Blob([new Uint8Array([9, 8, 7])])],
    ])
    const existing = [att('a1'), att('l1', 'LINK_PREVIEW', { url: 'https://example.com' })]
    const incoming = [att('a2'), att('a3'), att('l2', 'LINK_PREVIEW', { url: 'https://example.com' }), att('l3', 'LINK_PREVIEW', { url: 'https://other.example' })]
    const unique = await deduplicateAttachments(existing, incoming, async (id) => blobs.get(id))
    expect(unique.map((a) => a.id)).toEqual(['a3', 'l3'])
  })
})
