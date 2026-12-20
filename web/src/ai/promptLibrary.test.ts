import { describe, expect, it } from 'vitest'
import { EMPTY_LIBRARY, hiddenBuiltIns, mergeLibrary, resolveLibrary, sanitize, type PromptLibraryData } from './promptLibrary'
import { PROMPT_LIBRARY } from './agent'

const lib = (patch: Partial<PromptLibraryData>): PromptLibraryData => ({ ...EMPTY_LIBRARY, ...patch })

describe('prompt library', () => {
  it('starts as the built-in presets', () => {
    const groups = resolveLibrary(EMPTY_LIBRARY)
    expect(groups.map((g) => g.id)).toEqual(PROMPT_LIBRARY.map((g) => g.id))
    expect(groups.every((g, i) => g.builtIn && g.prompts.length === PROMPT_LIBRARY[i].prompts.length)).toBe(true)
  })

  it('adds own presets to built-in and own groups, and hides built-ins', () => {
    const first = PROMPT_LIBRARY[0].prompts[0]
    const groups = resolveLibrary(lib({
      groups: [{ id: 'g1', name: 'Work' }],
      prompts: [{ id: 'p1', groupId: 'plan', text: 'Mine in Plan' }, { id: 'p2', groupId: 'g1', text: 'Mine in Work' }],
      hidden: [first],
    }))
    const plan = groups.find((g) => g.id === 'plan')!
    expect(plan.prompts.map((p) => p.text)).not.toContain(first)
    expect(plan.prompts.at(-1)).toEqual({ text: 'Mine in Plan', builtIn: false, id: 'p1' })
    expect(plan.hiddenCount).toBe(1)
    expect(groups.at(-1)).toMatchObject({ id: 'g1', name: 'Work', builtIn: false, prompts: [{ text: 'Mine in Work' }] })
    expect(hiddenBuiltIns(lib({ hidden: [first] }))).toEqual([{ group: PROMPT_LIBRARY[0].group, text: first }])
  })

  it('drops malformed data and presets in groups that no longer exist', () => {
    expect(sanitize(null)).toBeNull()
    expect(sanitize({ updatedAt: 5, groups: [{ id: '', name: 'x' }, { id: 'g', name: ' A ' }], prompts: [{ id: 'p', groupId: 'gone', text: 'x' }, { id: 'q', groupId: 'g', text: ' ok ' }, 7], hidden: ['a', 'a', 3] }))
      .toEqual({ updatedAt: 5, groups: [{ id: 'g', name: 'A' }], prompts: [{ id: 'q', groupId: 'g', text: 'ok' }], hidden: ['a'] })
  })

  it('keeps the newer library after a sync; an absent one changes nothing', () => {
    const mine = lib({ updatedAt: 10, hidden: ['x'] })
    expect(mergeLibrary(mine, undefined)).toBe(mine)
    expect(mergeLibrary(mine, { updatedAt: 9, hidden: [] })).toBe(mine)
    expect(mergeLibrary(mine, { updatedAt: 11, hidden: ['y'] })).toEqual(lib({ updatedAt: 11, hidden: ['y'] }))
  })
})
