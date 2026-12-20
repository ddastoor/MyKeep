import { describe, expect, it } from 'vitest'
import catalog from '../../testdata/commands.json'
import { ALL_COMMANDS, commandsFirst, COMMAND_SCREENS, SEARCH_EXAMPLES, SETTING_LABELS, STATIC_COMMANDS, aiCommands, runCommand, searchCommands, type CommandHost } from './commands'
import { SCREENS, SETTINGS } from './ai/tools'
import { SHORTCUTS } from './ui/timeSavers'
import { NAV } from './nav'

/** A host that records each call, so every command can be shown to do something. */
function recorder() {
  const calls: string[] = []
  const host = new Proxy({}, { get: (_, name) => (...args: unknown[]) => { calls.push(`${String(name)}(${args.join(',')})`) } }) as CommandHost
  return { host, calls }
}

describe('search everywhere: commands (testdata/commands.json)', () => {
  it('runs every web command, and every command id is unique', () => {
    const ids = [...ALL_COMMANDS, ...aiCommands()].map((c) => c.id)
    expect(new Set(ids).size).toBe(ids.length)
    for (const c of [...ALL_COMMANDS, ...aiCommands()]) {
      const { host, calls } = recorder()
      expect(runCommand(c.id, host), c.id).toBe(true)
      expect(calls.length, c.id).toBe(1)
    }
    expect(runCommand('nope', recorder().host)).toBe(false)
  })

  it('has a command for every screen the assistant can open and every page in the menu', () => {
    const screens = new Set(Object.values(COMMAND_SCREENS))
    for (const { id } of NAV) expect(screens.has(id), `NAV entry "${id}" needs a command in testdata/commands.json`).toBe(true)
    const webName = (s: string) => (s === 'shared_lists' ? 'shared' : s)
    for (const s of SCREENS) expect(screens.has(webName(s)), `AI screen "${s}" needs a command`).toBe(true)
  })

  it('has a titled command for every AI setting and value, on both apps', () => {
    expect(Object.keys(SETTING_LABELS).sort()).toEqual(Object.keys(SETTINGS).sort())
    for (const [name, values] of Object.entries(SETTINGS)) expect(Object.keys(SETTING_LABELS[name].values).sort()).toEqual([...values].sort())
  })

  it('every catalog entry is well formed', () => {
    for (const c of catalog.commands) {
      expect(catalog.groups, c.id).toContain(c.group)
      expect(c.title.trim().length, c.id).toBeGreaterThan(2)
      for (const p of (c as { platforms?: string[] }).platforms ?? []) expect(['web', 'android']).toContain(p)
    }
  })

  it('shows the shortcut of every "Anywhere" and notes-list create shortcut', () => {
    const hints = new Map(STATIC_COMMANDS.filter((c) => c.shortcut).map((c) => [c.shortcut!, c.title]))
    for (const [k] of SHORTCUTS[0].keys) expect(hints.has(k.replace(/ \+ /g, '+')), k).toBe(true)
    for (const k of ['c', 'l', 't']) expect(hints.has(k), k).toBe(true)
  })

  it('ranks the shared search examples the same as Android', () => {
    for (const ex of SEARCH_EXAMPLES) expect(searchCommands(ex.query)[0]?.id ?? null, ex.query).toBe(ex.first)
  })

  it('">" lists commands only, AI presets need a key and a good match', () => {
    expect(searchCommands('>', { limit: 500 })).toHaveLength(ALL_COMMANDS.length)
    expect(searchCommands('> trash')[0].id).toBe('go_trash')
    expect(searchCommands('packing list beach').some((c) => c.group === 'Ask AI')).toBe(false)
    expect(searchCommands('packing list beach', { ai: true }).some((c) => c.group === 'Ask AI')).toBe(true)
    // Ctrl+K: commands above notes unless a note's title has the text and no command matches well.
    expect(commandsFirst('imort', searchCommands('imort'), ['HP all in one info'])).toBe(true)
    expect(commandsFirst('imort', searchCommands('imort'), ['Imort family recipes'])).toBe(false)
    expect(commandsFirst('trash', searchCommands('trash'), ['Trash day'])).toBe(true)
  })
})
