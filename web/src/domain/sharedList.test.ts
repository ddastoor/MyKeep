import { describe, expect, it } from 'vitest'
import { mergeItems, mergeText, parseDriveFileId, type SharedListItem } from './sharedList'

const it_ = (id: string, text: string, isChecked = false): SharedListItem => ({ id, text, isChecked, indentLevel: 0 })

describe('shared list merge (same as Android)', () => {
  it('keeps both sides\' changes', () => {
    const base = [it_('a', 'Milk'), it_('b', 'Eggs'), it_('c', 'Bread')]
    const local = [it_('a', 'Milk', true), it_('b', 'Eggs'), it_('n', 'Butter')] // ticked a, deleted c, added n after b
    const remote = [it_('a', 'Oat milk'), it_('b', 'Eggs'), it_('c', 'Bread'), it_('r', 'Jam')] // renamed a, added r
    expect(mergeItems(base, local, remote)).toEqual([
      { id: 'a', text: 'Oat milk', isChecked: true, indentLevel: 0 }, it_('b', 'Eggs'), it_('n', 'Butter'), it_('r', 'Jam'),
    ])
  })
  it('keeps an item deleted on one side when the other edited it', () => {
    expect(mergeItems([it_('a', 'x')], [], [it_('a', 'y')])).toEqual([it_('a', 'y')])
    expect(mergeItems([it_('a', 'x')], [it_('a', 'x', true)], [])).toEqual([it_('a', 'x', true)])
  })
  it('merges the title and reads Drive links', () => {
    expect(mergeText('T', 'T', 'R')).toBe('R')
    expect(mergeText('T', 'L', 'T')).toBe('L')
    expect(parseDriveFileId('https://drive.google.com/file/d/1AbCdEfGhIjK_lm/view?usp=sharing')).toBe('1AbCdEfGhIjK_lm')
    expect(parseDriveFileId('https://drive.google.com/open?id=1AbCdEfGhIjK')).toBe('1AbCdEfGhIjK')
    expect(parseDriveFileId('not a link')).toBe(null)
  })
})
