import { describe, expect, it } from 'vitest'
import { buildBundle, mergeBundle, noteToDto, type DriveSyncBundle } from './bundle'
import { newNote, type Tag } from '../model'

const tag = (id: string, name: string, parentId: string | null = null): Tag => ({ id, name, parentId, colorHex: 0xff3e6b5c, createdAt: 1 })

describe('Drive bundle merge', () => {
  it('reads a bundle written by the Android app (no v2 fields)', () => {
    const android: DriveSyncBundle = JSON.parse(`{"schemaVersion":1,"exportedAt":5,"tags":[{"id":"t1","name":"Work","colorHex":4282280796,"createdAt":1}],
      "notes":[{"id":"n1","title":"Hi","body":"there","noteType":"CHECKLIST","colorKey":"BLUE","isPinned":true,"isArchived":false,"isTrashed":false,"isLocked":false,
      "locationRadiusMeters":150.0,"createdAt":1,"updatedAt":10,"tagIds":["t1"],"checklist":[{"id":"c1","text":"milk","isChecked":true,"sortOrder":0,"indentLevel":1}]}]}`)
    const local = newNote({ id: 'n1', title: 'old', updatedAt: 5, attachments: [{ id: 'a1', type: 'IMAGE', caption: '', mimeType: 'image/png', durationMs: 0, createdAt: 1, transcript: '' }] })
    const m = mergeBundle({ notes: [local], tags: [], tombstones: [] }, android, 100)
    expect(m.upserted).toHaveLength(1)
    const n = m.upserted[0]
    expect(n.title).toBe('Hi')
    expect(n.noteType).toBe('CHECKLIST')
    expect(n.checklist[0]).toMatchObject({ text: 'milk', isChecked: true, indentLevel: 1 })
    expect(n.tagIds).toEqual(['t1'])
    // An old Android bundle says nothing about attachments: keep ours.
    expect(n.attachments).toHaveLength(1)
    expect(m.newTags.map((t) => t.name)).toEqual(['Work'])
  })

  it('in a schema 2 bundle a missing field means empty, and when-done fields pass through', () => {
    const local = newNote({ id: 'n1', updatedAt: 5, recurrenceRule: 'DAILY:1', sourceUrl: 'https://x' })
    const v2: DriveSyncBundle = JSON.parse(`{"schemaVersion":2,"tags":[],"notes":[{"id":"n1","title":"t","body":"","noteType":"TEXT","colorKey":"DEFAULT",
      "isPinned":false,"isArchived":false,"isTrashed":false,"isLocked":false,"createdAt":1,"updatedAt":10,"attachments":[],"whenDone":"ARCHIVE","expiresAt":99}]}`)
    const n = mergeBundle({ notes: [local], tags: [], tombstones: [] }, v2, 100).upserted[0]
    expect(n.recurrenceRule).toBeNull()
    expect(n.sourceUrl).toBeNull()
    expect(n.whenDone).toBe('ARCHIVE')
    expect(noteToDto(n)).toMatchObject({ whenDone: 'ARCHIVE', expiresAt: 99, doneAt: null })
    expect(buildBundle([n], [], null, []).schemaVersion).toBe(2)
  })

  it('keeps the newer local note (last write wins)', () => {
    const local = newNote({ id: 'n1', title: 'mine', updatedAt: 20 })
    const remote = buildBundle([newNote({ id: 'n1', title: 'theirs', updatedAt: 10 })], [], null, [])
    expect(mergeBundle({ notes: [local], tags: [], tombstones: [] }, remote).upserted).toHaveLength(0)
  })

  it('maps a remote tag to the local tag with the same name and parent', () => {
    const local = [tag('a', 'Work'), tag('b', 'Q4', 'a')]
    const remote = buildBundle([newNote({ id: 'n', tagIds: ['y'], updatedAt: 9 })], [tag('x', 'work'), tag('y', 'Q4', 'x')], null, [])
    const m = mergeBundle({ notes: [], tags: local, tombstones: [] }, remote)
    expect(m.newTags).toHaveLength(0)
    expect(m.upserted[0].tagIds).toEqual(['b'])
  })

  it('applies deletions newer than the note, and ignores older ones', () => {
    const a = newNote({ id: 'a', updatedAt: 10 })
    const b = newNote({ id: 'b', updatedAt: 50 })
    const now = 1000
    const remote: DriveSyncBundle = { notes: [], tags: [], deletedNotes: [{ id: 'a', deletedAt: 20 }, { id: 'b', deletedAt: 20 }] }
    const m = mergeBundle({ notes: [a, b], tags: [], tombstones: [] }, remote, now)
    expect(m.deleted).toEqual(['a'])
    expect(m.tombstones.map((t) => t.id)).toEqual(['a'])
  })

  it('does not resurrect a note deleted here', () => {
    const remote = buildBundle([newNote({ id: 'gone', updatedAt: 5 })], [], null, [])
    const m = mergeBundle({ notes: [], tags: [], tombstones: [{ id: 'gone', deletedAt: 9 }] }, remote, 100)
    expect(m.upserted).toHaveLength(0)
  })

  it('writes every field the Android DTO requires', () => {
    const dto = noteToDto(newNote({ title: 't' }))
    for (const k of ['id', 'title', 'body', 'noteType', 'colorKey', 'isPinned', 'isArchived', 'isTrashed', 'isLocked', 'createdAt', 'updatedAt']) {
      expect(dto).toHaveProperty(k)
    }
  })
})
