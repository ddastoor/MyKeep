// Search everywhere: every screen, create action, tool and setting the app reaches with the mouse,
// as commands the search bar and Ctrl+K can run. The list is testdata/commands.json, shared with
// Android (AppCommands.kt); settings commands come from the AI settings list (SETTINGS) and "Ask AI"
// rows from the AI presets (ai-actions.json). Tests fail if a screen, drawer or menu entry has no command.
import catalog from '../../testdata/commands.json'
import { SETTINGS } from './ai/tools'
import { actionPresets } from './ai/actions'

export interface AppCommand {
  id: string
  title: string
  group: string
  keywords: string[]
  /** Keyboard shortcut shown as a hint, if any. */
  shortcut?: string
}

interface CatalogEntry { id: string; title: string; group: string; keywords: string[]; shortcut?: { web?: string; android?: string }; platforms?: string[] }
interface SettingEntry { title: string; keywords: string[]; values: Record<string, string> }

export const COMMAND_GROUPS: string[] = catalog.groups
const ENTRIES = catalog.commands as CatalogEntry[]
export const SETTING_LABELS = catalog.settings as Record<string, SettingEntry>
export const SEARCH_EXAMPLES = catalog.searchExamples as { query: string; first: string | null }[]

/** The catalog's commands that the web app has, in catalog order. */
export const STATIC_COMMANDS: AppCommand[] = ENTRIES
  .filter((c) => !c.platforms || c.platforms.includes('web'))
  .map((c) => ({ id: c.id, title: c.title, group: c.group, keywords: c.keywords, shortcut: c.shortcut?.web }))

/** One command per setting the assistant may change and each of its values, e.g. "Theme: Dark". */
export const SETTING_COMMANDS: AppCommand[] = Object.entries(SETTINGS).flatMap(([name, values]) => {
  const s = SETTING_LABELS[name]
  return values.map((v) => ({
    id: `setting.${name}.${v}`,
    title: `${s.title}: ${s.values[v]}`,
    group: 'Settings',
    keywords: [...s.keywords, s.values[v], name.replace(/_/g, ' ')],
  }))
})

export const ALL_COMMANDS: AppCommand[] = [...STATIC_COMMANDS, ...SETTING_COMMANDS]

/** The AI presets as commands that open the assistant with the prompt ready to send. */
export function aiCommands(): AppCommand[] {
  return actionPresets().map((p, i) => ({ id: `ai.${i}`, title: p, group: 'Ask AI', keywords: [] }))
}

// ---------------- Matching (the same rules as AppCommands.score on Android) ----------------
export function normalize(s: string): string {
  return s.toLowerCase().replace(/[’‘]/g, "'").replace(/\s+/g, ' ').trim()
}
const words = (s: string) => normalize(s).split(/[^\p{L}\p{N}']+/u).filter(Boolean)

/** How well [c] matches [query]: 0 for no match, higher is better. */
export function score(c: AppCommand, query: string): number {
  const q = normalize(query)
  if (!q) return 0
  const t = normalize(c.title)
  const ks = c.keywords.map(normalize)
  const qw = words(q)
  if (t === q) return 1000
  if (t.startsWith(q)) return 800
  if (ks.includes(q)) return 700
  const tw = words(t)
  if (qw.length === 1 && tw.some((w) => w.startsWith(qw[0]))) return 600
  if (ks.some((k) => k.startsWith(q))) return 500
  const all = [...tw, ...ks.flatMap(words)]
  if (qw.length && qw.every((w) => all.some((x) => x.startsWith(w)))) return 400
  const hay = [t, ...ks, normalize(c.group)].join(' ')
  if (qw.length && qw.every((w) => hay.includes(w))) return 200
  return 0
}

/** True when the query asks for commands only ("> theme"). */
export const commandsOnly = (query: string) => query.trimStart().startsWith('>')
export const stripCommandPrefix = (query: string) => query.trimStart().replace(/^>\s*/, '')

/**
 * Commands matching [query], best first (ties keep catalog order). An empty query after ">" lists
 * every command. AI presets only appear when the assistant is set up, and only on a good match.
 */
export function searchCommands(query: string, opts: { ai?: boolean; limit?: number } = {}): AppCommand[] {
  const q = stripCommandPrefix(query)
  const limit = opts.limit ?? 6
  if (!normalize(q)) return commandsOnly(query) ? ALL_COMMANDS.slice(0, limit) : []
  const pool = opts.ai ? [...ALL_COMMANDS, ...aiCommands()] : ALL_COMMANDS
  return pool
    .map((c, i) => ({ c, i, s: score(c, q) }))
    .filter((x) => x.s > (x.c.group === 'Ask AI' ? 300 : 0))
    .sort((a, b) => b.s - a.s || a.i - b.i)
    .slice(0, limit)
    .map((x) => x.c)
}

// ---------------- Running ----------------
/** What a command needs from the app. App.tsx supplies the real one; tests a recording fake. */
export interface CommandHost {
  go: (path: string) => void
  newNote: (type: 'TEXT' | 'CHECKLIST') => void
  capture: (kind: 'drawing' | 'voice' | 'scan' | 'whatsapp' | 'place' | 'gphotos' | 'camera') => void
  pickImage: () => void
  daily: () => void
  journal: () => void
  floating: () => void
  agenda: () => void
  briefing: () => void
  random: () => void
  switcher: () => void
  commandPalette: () => void
  shortcuts: () => void
  sendClipboard: () => void
  syncNow: () => void
  install: () => void
  openUrl: (url: string) => void
  setSetting: (name: string, value: string) => void
  askAi: (prompt: string) => void
}

const GO: Record<string, string> = {
  go_notes: 'notes', go_reminders: 'reminders', go_archive: 'archive', go_trash: 'trash', go_tags: 'tags',
  go_templates: 'templates', go_vault: 'vault', go_sync: 'sync', go_duplicates: 'duplicates', go_timeline: 'timeline',
  go_dashboard: 'dashboard', go_habits: 'habits', go_graph: 'graph', go_map: 'map', go_stats: 'stats',
  go_shared_lists: 'shared', go_recent: 'recent', go_import: 'import', go_organise: 'organise',
  go_board: 'organise/board', go_week: 'organise/week', go_packing: 'organise/packing', go_cleanup: 'organise/cleanup',
  go_color_rules: 'organise/colors', go_expiry: 'expiry', go_ai: 'ai', go_gemini: 'gemini', go_ask: 'ask',
  go_settings: 'settings', find_replace: 'replace', activity: 'activity',
}
/** The web screen each "Go to" command opens (exported for the screen coverage test). */
export const COMMAND_SCREENS: Readonly<Record<string, string>> = GO

/** Runs a command; false if the id is unknown. */
export function runCommand(id: string, host: CommandHost): boolean {
  if (GO[id]) { host.go(GO[id]); return true }
  if (id.startsWith('setting.')) {
    const [, name, value] = id.split('.')
    if (!SETTINGS[name]?.includes(value)) return false
    host.setSetting(name, value)
    return true
  }
  if (id.startsWith('ai.')) {
    const p = actionPresets()[Number(id.slice(3))]
    if (p == null) return false
    host.askAi(p)
    return true
  }
  switch (id) {
    case 'new_note': host.newNote('TEXT'); return true
    case 'new_checklist': host.newNote('CHECKLIST'); return true
    case 'new_sketch': host.capture('drawing'); return true
    case 'new_voice': host.capture('voice'); return true
    case 'new_camera': host.capture('camera'); return true
    case 'new_video': host.capture('camera'); return true // the webcam dialog records photo or video
    case 'new_image': host.pickImage(); return true
    case 'scan_document': host.capture('scan'); return true
    case 'google_photos': host.capture('gphotos'); return true
    case 'maps_place': host.capture('place'); return true
    case 'whatsapp_import': host.capture('whatsapp'); return true
    case 'daily_note': host.daily(); return true
    case 'journal': host.journal(); return true
    case 'floating_note': host.floating(); return true
    case 'jump_to_note': host.switcher(); return true
    case 'find_command': host.commandPalette(); return true
    case 'agenda': host.agenda(); return true
    case 'briefing': host.briefing(); return true
    case 'random_note': host.random(); return true
    case 'send_clipboard': host.sendClipboard(); return true
    case 'sync_now': host.syncNow(); return true
    case 'install_app': host.install(); return true
    case 'shortcuts': host.shortcuts(); return true
    case 'privacy_policy': host.openUrl('./privacy.html'); return true
  }
  return false
}
