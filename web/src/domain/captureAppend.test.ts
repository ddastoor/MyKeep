import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote, type Attachment, type Tag } from '../model'
import { dailyKey, dailyTitle } from './timeSavers'
import {
  appendAttachmentsToNotePatch,
  appendChecklistItemsToNotePatch,
  appendDailyToNotePatch,
  appendPlaceToNotePatch,
  appendSectionToNotePatch,
  appendTargetLabel,
  appendTextToNotePatch,
  buildAppendedText,
  filterAppendableNotes,
  isAllowedImageUrl,
  parseAppendLines,
  sanitizeImageCaption,
} from './captureAppend'

describe('captureAppend domain logic', () => {
  const travelTag: Tag = { id: 'tag-travel', name: 'Travel', parentId: null, colorHex: 0xff3e6b5c, createdAt: 1 }
  const activeOld = newNote({ title: 'Goa Packing', body: 'Sunscreen and flip-flops', tagIds: ['tag-travel'], updatedAt: 100 })
  const activeNew = newNote({ title: 'Weekly Groceries', noteType: 'CHECKLIST', checklist: [newChecklistItem('Milk'), newChecklistItem('Eggs', { sortOrder: 1 })], updatedAt: 200 })
  const archived = newNote({ title: 'Goa 2024 Archive', body: 'Old hotel receipts', isArchived: true, updatedAt: 300 })
  const trashed = newNote({ title: 'Goa Trashed', body: 'Deleted note', isTrashed: true, updatedAt: 400 })
  const locked = newNote({ title: 'Goa Passport Vault', body: 'Secret', isLocked: true, updatedAt: 500 })
  const sensitive = newNote({ title: 'Goa Bank PIN', body: '1234', sensitiveKey: 'salt|key', updatedAt: 600 })
  const all = [activeOld, activeNew, archived, trashed, locked, sensitive]

  it('filters appendable notes: excludes trashed, locked, sensitive; gates archived; ranks title matches and newest first', () => {
    // Default (no query, includeArchived = false): only active notes, newest first.
    expect(filterAppendableNotes(all, [travelTag], '').map((n) => n.id)).toEqual([activeNew.id, activeOld.id])

    // Including archived brings archived note in (and never Trash, Vault, or Sensitive).
    expect(filterAppendableNotes(all, [travelTag], '', true).map((n) => n.id)).toEqual([archived.id, activeNew.id, activeOld.id])

    // Multi-token search matches across title, body, checklist items, and tags.
    expect(filterAppendableNotes(all, [travelTag], 'travel sunscreen').map((n) => n.id)).toEqual([activeOld.id])
    expect(filterAppendableNotes(all, [travelTag], 'eggs').map((n) => n.id)).toEqual([activeNew.id])
    expect(filterAppendableNotes(all, [travelTag], 'goa', true).map((n) => n.id)).toEqual([archived.id, activeOld.id])
    expect(filterAppendableNotes(all, [travelTag], 'vault', true)).toEqual([])
    expect(filterAppendableNotes(all, [travelTag], 'bank', true)).toEqual([])
    expect(filterAppendableNotes(all, [travelTag], 'trashed', true)).toEqual([])
  })

  it('builds neat appended text and handles blank inputs', () => {
    expect(buildAppendedText('', 'Hello')).toBe('Hello')
    expect(buildAppendedText('Line 1   \n\n', '  Line 2  ')).toBe('Line 1\n\nLine 2')
    expect(buildAppendedText('Line 1', '   ')).toBe('Line 1')
    expect(parseAppendLines('- [ ] Milk\n* Eggs\n1. Bread\n  \n• Coffee')).toEqual(['Milk', 'Eggs', 'Bread', 'Coffee'])
  })

  it('appends text neatly to TEXT notes and as visible checklist items on CHECKLIST notes', () => {
    expect(appendTextToNotePatch(activeOld, '   ')).toBeNull()
    expect(appendTextToNotePatch(activeOld, 'Book airport taxi')).toEqual({
      body: 'Sunscreen and flip-flops\n\nBook airport taxi',
    })

    const clPatch = appendTextToNotePatch(activeNew, '- Butter\nCheese')!
    expect(clPatch.body).toBeUndefined()
    expect(clPatch.checklist?.map((c) => [c.text, c.sortOrder, c.isChecked])).toEqual([
      ['Milk', 0, false],
      ['Eggs', 1, false],
      ['Butter', 2, false],
      ['Cheese', 3, false],
    ])
  })

  it('appends checklist items as real rows on CHECKLIST notes and as - [ ] tasks on TEXT notes', () => {
    expect(appendChecklistItemsToNotePatch(activeOld, ['  ', ''])).toBeNull()
    expect(appendChecklistItemsToNotePatch(activeOld, ['Book cab', 'Confirm hotel'])).toEqual({
      body: 'Sunscreen and flip-flops\n\n- [ ] Book cab\n- [ ] Confirm hotel',
    })

    const clPatch = appendChecklistItemsToNotePatch(activeNew, ['Bread'])!
    expect(clPatch.checklist?.map((c) => c.text)).toEqual(['Milk', 'Eggs', 'Bread'])
    expect(clPatch.checklist?.[2].sortOrder).toBe(2)
  })

  it('appends attachments + optional transcript and place details cleanly', () => {
    const att: Attachment = { id: 'a1', type: 'VOICE', caption: 'Voice', mimeType: 'audio/webm', durationMs: 3000, createdAt: 1, transcript: 'Call hotel' }
    const p1 = appendAttachmentsToNotePatch(activeOld, [att], 'Call hotel')!
    expect(p1.attachments).toHaveLength(1)
    expect(p1.body).toBe('Sunscreen and flip-flops\n\nCall hotel')

    const placePatch = appendPlaceToNotePatch(activeOld, 'Baga Beach', 'North Goa, India', 15.55, 73.75)!
    expect(placePatch.body).toContain('**Baga Beach**\nNorth Goa, India')
    expect(placePatch.locationName).toBe('Baga Beach')
    expect(placePatch.locationLat).toBe(15.55)

    // Existing note location is preserved when appending a second place.
    const withLoc = { ...activeOld, locationName: 'Airport', locationAddress: 'Dabolim' }
    const placePatch2 = appendPlaceToNotePatch(withLoc, 'Café', 'Panjim', 15.49, 73.82)!
    expect(placePatch2.locationName).toBeUndefined()
    expect(placePatch2.body).toContain('**Café**\nPanjim')
  })

  it('validates image URLs and formats captions/labels safely', () => {
    expect(isAllowedImageUrl('https://example.com/a.jpg')).toBe(true)
    expect(isAllowedImageUrl('http://example.com/a.png')).toBe(true)
    expect(isAllowedImageUrl('javascript:alert(1)')).toBe(false)
    expect(isAllowedImageUrl('data:image/png;base64,abc')).toBe(false)
    expect(isAllowedImageUrl('not a url')).toBe(false)

    expect(sanitizeImageCaption('Sunset   Beach', 'Flickr')).toBe('Sunset Beach · Flickr')
    expect(sanitizeImageCaption('Wikimedia Sunset', 'Wikimedia')).toBe('Wikimedia Sunset')
    expect(sanitizeImageCaption('', '')).toBe('Web image')

    const longNote = newNote({ title: 'A very long note title that definitely exceeds thirty six characters in length' })
    expect(appendTargetLabel(longNote).length).toBeLessThanOrEqual(36)
    expect(appendTargetLabel(longNote).endsWith('…')).toBe(true)
  })

  it('appends today daily note heading + items (today or carry-over) neatly into TEXT and CHECKLIST targets', () => {
    const yesterday = new Date(2026, 11, 22, 9, 0).getTime()
    const today = new Date(2026, 11, 23, 9, 0).getTime()
    const heading = dailyTitle(today)

    const prevDaily = newNote({
      title: dailyTitle(yesterday),
      noteType: 'CHECKLIST',
      sourceFingerprint: dailyKey(yesterday),
      checklist: [
        newChecklistItem('Pay electricity bill', { sortOrder: 0, isChecked: false }),
        newChecklistItem('Done yesterday', { sortOrder: 1, isChecked: true }),
        newChecklistItem('Call plumber', { sortOrder: 2, isChecked: false, indentLevel: 1 }),
      ],
    })

    // 1. Carry-over from yesterday when no daily note exists for today yet.
    const textPatch = appendDailyToNotePatch(activeOld, [prevDaily, activeOld], today)
    expect(textPatch.body).toBe(`Sunscreen and flip-flops\n\n## ${heading}\n- [ ] Pay electricity bill\n  - [ ] Call plumber`)

    const clPatch = appendDailyToNotePatch(activeNew, [prevDaily, activeNew], today)
    expect(clPatch.checklist?.map((c) => c.text)).toEqual(['Milk', 'Eggs', heading, 'Pay electricity bill', 'Call plumber'])
    expect(clPatch.checklist?.[4].indentLevel).toBe(1)

    // 2. Uses today's standalone daily note items & body when present (leaving standalone note untouched).
    const todayDaily = newNote({
      title: heading,
      body: 'Focus: ship v1.69.1',
      noteType: 'CHECKLIST',
      sourceFingerprint: dailyKey(today),
      checklist: [
        newChecklistItem('Fix audio playback', { sortOrder: 0, isChecked: true }),
        newChecklistItem('Verify APK', { sortOrder: 1, isChecked: false }),
      ],
    })
    const fromToday = appendDailyToNotePatch(activeOld, [prevDaily, todayDaily, activeOld], today)
    expect(fromToday.body).toBe(`Sunscreen and flip-flops\n\n## ${heading}\nFocus: ship v1.69.1\n- [x] Fix audio playback\n- [ ] Verify APK`)

    // 3. Clean starter when no daily notes exist yet.
    const emptyText = appendDailyToNotePatch(activeOld, [activeOld], today)
    expect(emptyText.body).toBe(`Sunscreen and flip-flops\n\n## ${heading}\n- [ ]`)
    const emptyCl = appendDailyToNotePatch(activeNew, [activeNew], today)
    expect(emptyCl.checklist?.map((c) => c.text)).toEqual(['Milk', 'Eggs', heading])

    // 4. Target is today's daily note itself -> doesn't duplicate its own items.
    const selfPatch = appendDailyToNotePatch(todayDaily, [todayDaily], today)
    expect(selfPatch.checklist?.map((c) => c.text)).toEqual(['Fix audio playback', 'Verify APK', heading])
  })

  it('appends agenda/journal sections cleanly onto TEXT and CHECKLIST targets', () => {
    const tPatch = appendSectionToNotePatch(activeOld, 'Journal · Wed, 23 Dec 2026', 'What went well today?')!
    expect(tPatch.body).toBe('Sunscreen and flip-flops\n\n## Journal · Wed, 23 Dec 2026\n\nWhat went well today?')

    const cPatch = appendSectionToNotePatch(activeNew, 'Agenda · Wed, 23 Dec 2026', '- 10:00 Standup\n- 15:00 Design review')!
    expect(cPatch.checklist?.map((c) => c.text)).toEqual(['Milk', 'Eggs', 'Agenda · Wed, 23 Dec 2026', '10:00 Standup', '15:00 Design review'])
    expect(appendSectionToNotePatch(activeOld, '  ', '  ')).toBeNull()
  })
})
