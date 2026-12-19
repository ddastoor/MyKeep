import { describe, expect, it } from 'vitest'
import { newChecklistItem, newNote } from '../model'
import * as wd from './whenDone'

describe('when done', () => {
  const list = (checked: boolean[]) => newNote({ noteType: 'CHECKLIST', whenDone: wd.SELF_DESTRUCT, checklist: checked.map((c, i) => newChecklistItem(`i${i}`, { isChecked: c })) })
  it('is due when the last item is ticked or the end date passes', () => {
    expect(wd.isDue(list([true, false]), 10)).toBe(false)
    expect(wd.isDue(list([true, true]), 10)).toBe(true)
    expect(wd.isDue(newNote({ whenDone: wd.ARCHIVE, expiresAt: 5 }), 10)).toBe(true)
    expect(wd.isDue({ ...list([true]), doneAt: 3 }, 10)).toBe(false)
    expect(wd.isDue({ ...list([true]), whenDone: null }, 10)).toBe(false)
  })
  it('asks before trashing pinned, locked or sensitive notes', () => {
    expect(wd.decide(list([true]), 100)).toEqual({ kind: 'countdown', destructAt: 100 + wd.GRACE_MS })
    expect(wd.decide({ ...list([true]), isPinned: true }, 100)).toEqual({ kind: 'ask' })
    expect(wd.decide({ ...list([true]), whenDone: wd.ARCHIVE }, 100)).toEqual({ kind: 'archive' })
  })
  it('labels the countdown like Android', () => {
    expect(wd.countdownLabel(wd.GRACE_MS, 0)).toBe('Self-destructs in 24 h')
    expect(wd.countdownLabel(40 * 60_000, 0)).toBe('Self-destructs in 40 min')
    expect(wd.countdownBadge(-1, 0)).toBe('soon')
  })
})
