// The app actions the AI assistant can take, as tools the model calls. The same tools, with the
// same names, arguments and results, are in the Android app (com.example.ai.AiTools).
//
// Private notes (vault-locked or with their own password) are never searchable, readable or
// changeable here: the model doesn't even learn their titles. Every change is recorded so the
// whole turn can be undone with one tap.
import { isPrivate, newChecklistItem, noteColor, NOTE_COLORS, sortedChecklist, type Note, type Tag } from '../model'
import { fullText, tokenize } from '../domain/insights'
import type { ToolCall, ToolSpec } from './providers'

/** What the tools need from the app; the web binds it to the store (see storePort.ts). */
export interface NotesPort {
  /** Every note, with private ones still sealed (they are skipped). */
  notes(): Note[]
  tags(): Tag[]
  tagPath(tagId: string): string
  create(partial: Partial<Note>, label: string): Promise<Note>
  save(note: Note, label: string): Promise<void>
  ensureTag(path: string): Promise<Tag | null>
  /** Keeps the note's current state in its history before the AI changes it. */
  snapshot(note: Note, label: string): Promise<void>
  /** Merges [otherIds] into [primaryId] (text, list, tags, attachments); the others go to Trash. */
  merge(primaryId: string, otherIds: string[]): Promise<void>
}

export interface TurnEffects {
  /** Notes to show under the reply, in order. */
  sources: string[]
  /** Short lines describing what changed, e.g. "Created “Packing list”". */
  actions: string[]
  /** Note states before this turn changed them (first snapshot per note). */
  before: Note[]
  /** Notes this turn created. */
  created: string[]
  /** A note the assistant asked the app to open. */
  open?: string
}
export const emptyEffects = (): TurnEffects => ({ sources: [], actions: [], before: [], created: [] })

const colorKeys = NOTE_COLORS.map((c) => c.key)
const STR = { type: 'string' } as const
const STRS = (description: string) => ({ type: 'array' as const, items: { type: 'string' as const }, description })
const IDS = STRS('Note ids from search_notes or get_note results')

export const TOOLS: ToolSpec[] = [
  {
    name: 'search_notes',
    description: 'Find notes by words in their title, text, list items, tags or attachments, and/or by filters. With no query, lists notes matching the filters, newest first. Returns ids and short snippets.',
    parameters: {
      type: 'object',
      properties: {
        query: { type: 'string', description: 'Words to look for. Try synonyms or another language if nothing is found.' },
        tag: { type: 'string', description: 'Only notes with this tag (or its sub-tags)' },
        where: { type: 'string', enum: ['notes', 'archive', 'trash', 'all'], description: 'notes = main list (default), archive, trash, or all but trash' },
        has_reminder: { type: 'boolean', description: 'Only notes with (true) or without (false) a time reminder' },
        type: { type: 'string', enum: ['text', 'checklist'] },
        limit: { type: 'integer', description: 'Most results to return, default 10, at most 25' },
      },
    },
  },
  {
    name: 'get_note',
    description: 'Read one note in full: title, text, checklist items, tags, color, reminder, dates and attachment text.',
    parameters: { type: 'object', properties: { id: { ...STR, description: 'The note id' } }, required: ['id'] },
  },
  {
    name: 'list_tags',
    description: 'List every tag (nested tags as Parent/Child) with how many notes have it.',
    parameters: { type: 'object', properties: {} },
  },
  {
    name: 'create_note',
    description: 'Create a note. Give items to make a checklist instead of a text note.',
    parameters: {
      type: 'object',
      properties: {
        title: STR,
        body: { type: 'string', description: 'The note text (Markdown is fine). Leave out for a checklist.' },
        items: STRS('Checklist items; makes the note a checklist'),
        tags: STRS('Tag names; use Parent/Child for nested tags. New tags are created.'),
        color: { type: 'string', enum: colorKeys },
        pinned: { type: 'boolean' },
        reminder: { type: 'string', description: 'Reminder time in the user\'s local time, YYYY-MM-DDTHH:MM' },
      },
    },
  },
  {
    name: 'update_note',
    description: 'Change a note. Only the fields you give change. Use append_text or add_items to add without rewriting.',
    parameters: {
      type: 'object',
      properties: {
        id: STR,
        title: STR,
        body: { type: 'string', description: 'Replaces the whole text' },
        append_text: { type: 'string', description: 'Added as a new paragraph at the end of the text' },
        items: STRS('Replaces the whole checklist (makes it a checklist)'),
        add_items: STRS('Added to the end of the checklist (makes it a checklist)'),
        check_items: STRS('Tick the items whose text contains these words'),
        uncheck_items: STRS('Untick the items whose text contains these words'),
        color: { type: 'string', enum: colorKeys },
      },
      required: ['id'],
    },
  },
  {
    name: 'tag_notes',
    description: 'Add and/or remove tags on notes. New tags are created.',
    parameters: { type: 'object', properties: { ids: IDS, add: STRS('Tags to add'), remove: STRS('Tags to remove') }, required: ['ids'] },
  },
  {
    name: 'set_reminder',
    description: 'Set a time reminder on notes, or clear it when at is left out.',
    parameters: { type: 'object', properties: { ids: IDS, at: { type: 'string', description: 'Local time, YYYY-MM-DDTHH:MM' } }, required: ['ids'] },
  },
  {
    name: 'organize_notes',
    description: 'Pin, unpin, archive, unarchive, move to trash, or restore from trash.',
    parameters: {
      type: 'object',
      properties: { ids: IDS, action: { type: 'string', enum: ['pin', 'unpin', 'archive', 'unarchive', 'trash', 'restore'] } },
      required: ['ids', 'action'],
    },
  },
  {
    name: 'show_notes',
    description: 'Show notes to the user as tappable cards under your reply. Use it whenever the user asks to find, list or see notes.',
    parameters: { type: 'object', properties: { ids: IDS }, required: ['ids'] },
  },
  {
    name: 'open_note',
    description: 'Open a note on screen for the user, when they ask to open or go to it.',
    parameters: { type: 'object', properties: { id: STR }, required: ['id'] },
  },
]

// ---------------- Helpers ----------------
const pad = (n: number) => String(n).padStart(2, '0')
/** Local time as YYYY-MM-DDTHH:MM. */
export function localIso(ms: number): string {
  const d = new Date(ms)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}
/** Reads YYYY-MM-DD[THH:MM[:SS]] as local time (a date alone means 09:00); an explicit offset is honoured. */
export function parseLocalTime(text: string): number | null {
  const s = text.trim()
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{1,2}):(\d{2})(?::(\d{2}))?)?$/.exec(s)
  if (m) {
    const d = new Date(+m[1], +m[2] - 1, +m[3], m[4] ? +m[4] : 9, m[5] ? +m[5] : 0, m[6] ? +m[6] : 0)
    return Number.isNaN(d.getTime()) ? null : d.getTime()
  }
  const t = Date.parse(s)
  return Number.isNaN(t) ? null : t
}

function title(n: Note): string {
  return n.title.trim() || n.body.trim().split('\n')[0].slice(0, 60) || sortedChecklist(n)[0]?.text.slice(0, 60) || 'Untitled'
}
function strs(v: unknown): string[] {
  if (Array.isArray(v)) return v.map((x) => String(x ?? '').trim()).filter(Boolean)
  if (typeof v === 'string' && v.trim()) return [v.trim()]
  return []
}
function str(v: unknown): string | undefined { return typeof v === 'string' ? v : v == null ? undefined : String(v) }

function snippet(n: Note, words: string[]): string {
  const text = fullText(n).replace(/\s+/g, ' ').trim()
  if (!words.length) return text.slice(0, 160)
  const lower = text.toLowerCase()
  let at = -1
  for (const w of words) { const i = lower.indexOf(w); if (i >= 0 && (at < 0 || i < at)) at = i }
  const start = Math.max(0, at - 50)
  return (start > 0 ? '…' : '') + text.slice(start, start + 160)
}

function summary(n: Note, port: NotesPort, words: string[] = []) {
  return {
    id: n.id, title: title(n), snippet: snippet(n, words),
    type: n.noteType === 'CHECKLIST' ? 'checklist' : 'text',
    tags: n.tagIds.map((t) => port.tagPath(t).replace(/ › /g, '/')).filter(Boolean),
    pinned: n.isPinned, archived: n.isArchived, trashed: n.isTrashed,
    reminder: n.reminderTimeMillis ? localIso(n.reminderTimeMillis) : null,
    updated: localIso(n.updatedAt).slice(0, 10),
  }
}

/** Searches the readable notes; private notes are only counted. */
export function searchNotes(port: NotesPort, args: Record<string, unknown>) {
  const where = str(args.where) ?? 'notes'
  const limit = Math.max(1, Math.min(25, Number(args.limit) || 10))
  const all = port.notes()
  const inScope = (n: Note) => where === 'trash' ? n.isTrashed : where === 'archive' ? n.isArchived && !n.isTrashed : where === 'all' ? !n.isTrashed : !n.isArchived && !n.isTrashed
  const scoped = all.filter(inScope)
  const locked = scoped.filter(isPrivate).length
  let list = scoped.filter((n) => !isPrivate(n))
  const tagName = str(args.tag)?.trim().toLowerCase()
  if (tagName) {
    const tags = port.tags()
    const wanted = tags.filter((t) => t.name.toLowerCase() === tagName.split(/[/›]/).pop()!.trim() || port.tagPath(t.id).toLowerCase().replace(/ › /g, '/') === tagName)
    const ids = new Set<string>()
    const add = (id: string) => { if (ids.has(id)) return; ids.add(id); tags.filter((c) => c.parentId === id).forEach((c) => add(c.id)) }
    wanted.forEach((t) => add(t.id))
    list = list.filter((n) => n.tagIds.some((t) => ids.has(t)))
  }
  if (typeof args.has_reminder === 'boolean') list = list.filter((n) => (n.reminderTimeMillis != null) === args.has_reminder)
  if (args.type === 'checklist') list = list.filter((n) => n.noteType === 'CHECKLIST')
  if (args.type === 'text') list = list.filter((n) => n.noteType !== 'CHECKLIST')

  const query = str(args.query)?.trim() ?? ''
  const words = tokenize(query)
  let scored: { n: Note; score: number }[]
  if (!query) {
    scored = list.map((n) => ({ n, score: 0 }))
    scored.sort((a, b) => Number(b.n.isPinned) - Number(a.n.isPinned) || b.n.updatedAt - a.n.updatedAt)
  } else {
    const phrase = query.toLowerCase()
    scored = list.map((n) => {
      const body = fullText(n).toLowerCase()
      const titleWords = new Set(tokenize(n.title))
      const bodyWords = new Set(tokenize(body))
      const tagWords = new Set(n.tagIds.flatMap((t) => tokenize(port.tagPath(t))))
      let score = body.includes(phrase) ? 4 : 0
      for (const w of words) {
        if (titleWords.has(w)) score += 3
        if (tagWords.has(w)) score += 2
        if (bodyWords.has(w)) score += 1
        else if (w.length >= 4 && body.includes(w)) score += 0.5
      }
      return { n, score }
    }).filter((x) => x.score > 0)
    scored.sort((a, b) => b.score - a.score || b.n.updatedAt - a.n.updatedAt)
  }
  return {
    count: scored.length,
    notes: scored.slice(0, limit).map((x) => summary(x.n, port, words.length ? words : phrase(query))),
    ...(locked ? { locked_notes_not_searched: locked } : {}),
  }
}
const phrase = (q: string) => (q ? [q.toLowerCase()] : [])

function readable(port: NotesPort, id: unknown): Note | string {
  const n = port.notes().find((x) => x.id === String(id ?? ''))
  if (!n) return 'No note has that id. Search for it first.'
  if (isPrivate(n)) return 'That note is locked and private; it can\'t be read or changed here.'
  return n
}

function detail(n: Note, port: NotesPort) {
  const body = n.body.length > 8000 ? n.body.slice(0, 8000) + '\n…(cut)' : n.body
  return {
    ...summary(n, port), snippet: undefined, body,
    items: n.noteType === 'CHECKLIST' ? sortedChecklist(n).map((c) => ({ text: c.text, done: c.isChecked })) : undefined,
    color: noteColor(n.colorKey).key,
    created: localIso(n.createdAt).slice(0, 10),
    attachments: n.attachments.length ? n.attachments.map((a) => ({ type: a.type.toLowerCase(), text: [a.caption, a.transcript].filter((x) => x?.trim()).join(' — ') || undefined })) : undefined,
    location: n.locationName ?? undefined,
  }
}

async function tagIds(port: NotesPort, names: string[]): Promise<string[]> {
  const out: string[] = []
  for (const name of names) { const t = await port.ensureTag(name); if (t && !out.includes(t.id)) out.push(t.id) }
  return out
}
function findTagIds(port: NotesPort, names: string[]): string[] {
  const lower = names.map((n) => n.toLowerCase().replace(/ › /g, '/'))
  return port.tags().filter((t) => lower.includes(t.name.toLowerCase()) || lower.includes(port.tagPath(t.id).toLowerCase().replace(/ › /g, '/'))).map((t) => t.id)
}

/** Keeps a note's state so Undo can put it back (and a "Before AI" version of its content). */
export const rememberBefore = (fx: TurnEffects, n: Note, port: NotesPort) => remember(fx, n, port, true)
async function remember(fx: TurnEffects, n: Note, port: NotesPort, content = false) {
  if (fx.before.some((b) => b.id === n.id) || fx.created.includes(n.id)) return
  fx.before.push(structuredClone(n))
  if (content) await port.snapshot(n, 'Before AI')
}
function addSource(fx: TurnEffects, id: string) { if (!fx.sources.includes(id)) fx.sources.push(id) }
const quote = (n: Note) => `“${title(n)}”`

/** Runs one tool call; the result goes back to the model. Errors come back as { error }. */
export async function runTool(call: ToolCall, port: NotesPort, fx: TurnEffects): Promise<unknown> {
  const a = call.args ?? {}
  try {
    switch (call.name) {
      case 'search_notes': return searchNotes(port, a)
      case 'get_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        return detail(n, port)
      }
      case 'list_tags': {
        const notes = port.notes().filter((n) => !n.isTrashed && !isPrivate(n))
        return { tags: port.tags().map((t) => ({ tag: port.tagPath(t.id).replace(/ › /g, '/'), notes: notes.filter((n) => n.tagIds.includes(t.id)).length })).sort((x, y) => x.tag.localeCompare(y.tag)) }
      }
      case 'create_note': {
        const items = strs(a.items)
        const reminder = str(a.reminder) ? parseLocalTime(String(a.reminder)) : null
        if (str(a.reminder) && reminder == null) return { error: 'reminder must be YYYY-MM-DDTHH:MM' }
        const t = str(a.title)?.trim() ?? ''
        const body = str(a.body) ?? ''
        if (!t && !body.trim() && !items.length) return { error: 'Give a title, body or items.' }
        const n = await port.create({
          title: t, body,
          noteType: items.length ? 'CHECKLIST' : 'TEXT',
          checklist: items.map((text, i) => newChecklistItem(text, { sortOrder: i })),
          tagIds: await tagIds(port, strs(a.tags)),
          colorKey: a.color ? noteColor(String(a.color)).key : 'DEFAULT',
          isPinned: a.pinned === true,
          reminderTimeMillis: reminder,
        }, 'Created by AI')
        fx.created.push(n.id)
        addSource(fx, n.id)
        fx.actions.push(`Created ${quote(n)}${reminder ? ` with a reminder for ${new Date(reminder).toLocaleString()}` : ''}`)
        return { created: summary(n, port) }
      }
      case 'update_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        if (n.isTrashed) return { error: 'That note is in the trash. Restore it first.' }
        await remember(fx, n, port, true)
        const next: Note = { ...n, checklist: sortedChecklist(n).map((c) => ({ ...c })) }
        const changes: string[] = []
        if (str(a.title) != null) { next.title = String(a.title); changes.push('title') }
        if (str(a.body) != null) { next.body = String(a.body); changes.push('text') }
        if (str(a.append_text)?.trim()) { next.body = next.body.trim() ? `${next.body.replace(/\s+$/, '')}\n\n${a.append_text}` : String(a.append_text); changes.push('text') }
        const items = Array.isArray(a.items) ? strs(a.items) : null
        if (items) { next.noteType = 'CHECKLIST'; next.checklist = items.map((text, i) => newChecklistItem(text, { sortOrder: i })); changes.push('list') }
        const add = strs(a.add_items)
        if (add.length) {
          next.noteType = 'CHECKLIST'
          next.checklist = [...next.checklist, ...add.map((text, i) => newChecklistItem(text, { sortOrder: next.checklist.length + i }))]
          changes.push(`${add.length} item${add.length === 1 ? '' : 's'} added`)
        }
        const mark = (words: string[], checked: boolean) => {
          let count = 0
          for (const w of words.map((x) => x.toLowerCase())) {
            for (const c of next.checklist) if (c.text.toLowerCase().includes(w) && c.isChecked !== checked) { c.isChecked = checked; count++ }
          }
          return count
        }
        const ticked = mark(strs(a.check_items), true)
        const unticked = mark(strs(a.uncheck_items), false)
        if (ticked) changes.push(`${ticked} ticked`)
        if (unticked) changes.push(`${unticked} unticked`)
        if (a.color) { next.colorKey = noteColor(String(a.color)).key; changes.push('color') }
        if (!changes.length) return { error: 'Nothing to change: give title, body, append_text, items, add_items, check_items, uncheck_items or color.' }
        await port.save(next, 'Changed by AI')
        addSource(fx, n.id)
        fx.actions.push(`Updated ${quote(next)} (${[...new Set(changes)].join(', ')})`)
        return { updated: detail(next, port) }
      }
      case 'tag_notes': {
        const add = strs(a.add)
        const remove = strs(a.remove)
        const addIds = await tagIds(port, add)
        const removeIds = findTagIds(port, remove)
        const done: string[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          await remember(fx, n, port)
          const tags = [...new Set([...n.tagIds.filter((t) => !removeIds.includes(t)), ...addIds])]
          await port.save({ ...n, tagIds: tags }, 'Tagged by AI')
          addSource(fx, n.id)
          done.push(quote(n))
        }
        if (!done.length) return { error: 'None of those notes could be changed.' }
        fx.actions.push(`${add.length ? `Tagged ${add.join(', ')}` : 'Removed tags'}${add.length && remove.length ? `, removed ${remove.join(', ')}` : ''} on ${done.length === 1 ? done[0] : `${done.length} notes`}`)
        return { changed: done.length }
      }
      case 'set_reminder': {
        const at = str(a.at)?.trim() ? parseLocalTime(String(a.at)) : null
        if (str(a.at)?.trim() && at == null) return { error: 'at must be YYYY-MM-DDTHH:MM' }
        const done: Note[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          await remember(fx, n, port)
          await port.save({ ...n, reminderTimeMillis: at }, at ? 'Reminder set by AI' : 'Reminder cleared by AI')
          addSource(fx, n.id)
          done.push(n)
        }
        if (!done.length) return { error: 'None of those notes could be changed.' }
        const which = done.length === 1 ? quote(done[0]) : `${done.length} notes`
        fx.actions.push(at ? `Reminder on ${which} for ${new Date(at).toLocaleString()}` : `Cleared the reminder on ${which}`)
        return { changed: done.length, at: at ? localIso(at) : null }
      }
      case 'organize_notes': {
        const action = String(a.action ?? '')
        const done: Note[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          await remember(fx, n, port)
          const patch: Partial<Note> =
            action === 'pin' ? { isPinned: true, isArchived: false }
            : action === 'unpin' ? { isPinned: false }
            : action === 'archive' ? { isArchived: true, isPinned: false }
            : action === 'unarchive' ? { isArchived: false }
            : action === 'trash' ? { isTrashed: true, isPinned: false, trashedAt: Date.now() }
            : action === 'restore' ? { isTrashed: false, trashedAt: null }
            : {}
          if (!Object.keys(patch).length) return { error: 'Unknown action' }
          await port.save({ ...n, ...patch }, 'Organised by AI')
          if (action !== 'trash') addSource(fx, n.id)
          done.push(n)
        }
        if (!done.length) return { error: 'None of those notes could be changed.' }
        const verb: Record<string, string> = { pin: 'Pinned', unpin: 'Unpinned', archive: 'Archived', unarchive: 'Unarchived', trash: 'Moved to trash', restore: 'Restored' }
        fx.actions.push(`${verb[action]} ${done.length === 1 ? quote(done[0]) : `${done.length} notes`}`)
        return { changed: done.length }
      }
      case 'show_notes': {
        let shown = 0
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          addSource(fx, n.id)
          shown++
        }
        return { shown }
      }
      case 'open_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        fx.open = n.id
        addSource(fx, n.id)
        return { opened: true }
      }
      default: return { error: `Unknown tool ${call.name}` }
    }
  } catch (e) {
    return { error: (e as Error).message || 'That didn\'t work.' }
  }
}

/** Puts every note this turn touched back the way it was, and trashes the notes it created. */
export async function undoEffects(fx: TurnEffects, port: NotesPort) {
  for (const before of fx.before) await port.save(before, 'Undid AI change')
  for (const id of fx.created) {
    const n = port.notes().find((x) => x.id === id)
    if (n && !n.isTrashed) await port.save({ ...n, isTrashed: true, isPinned: false, trashedAt: Date.now() }, 'Undid AI change')
  }
}
