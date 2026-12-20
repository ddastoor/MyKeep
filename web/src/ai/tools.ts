// The app actions the AI assistant can take, as tools the model calls. The same tools, with the
// same names, arguments and results, are in the Android app (com.example.ai.AiTools).
//
// Private notes (vault-locked or with their own password) are never searchable, readable or
// changeable here: the model doesn't even learn their titles. Every change is recorded so the
// whole turn can be undone with one tap.
import { isPrivate, newChecklistItem, noteColor, NOTE_COLORS, sortedChecklist, type Attachment, type ChecklistItem, type Note, type Tag } from '../model'
import { fullText, tokenize } from '../domain/insights'
import { combine } from '../domain/mergeSuggestions'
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
  /** Copies attachments (and their files) for a new note; the originals keep theirs. */
  copyAttachments(attachments: Attachment[]): Promise<Attachment[]>
  /**
   * True for a locked note the AI may use: only when the user switched on "Include locked notes"
   * and the note is unlocked right now (vault PIN, or the note's own password this session).
   */
  canUsePrivate?(note: Note): boolean
}

/** A change the user approves before it happens (merge, split, move). */
export interface Approval {
  title: string
  lines: string[]
  /** A plan's button says "Run the doable steps"; other approvals say "Apply". */
  kind?: 'change' | 'plan'
}
/** Asks the user; resolves true to go ahead. Without one, changes go ahead (tests, scripts). */
export type Confirm = (a: Approval) => Promise<boolean>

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
  /** Steps the app can't do yet, for the AI wish list. */
  wishes: string[]
  /** The user approved a plan this turn, so its merge, split and move steps don't ask again. */
  planApproved?: boolean
}
export const emptyEffects = (): TurnEffects => ({ sources: [], actions: [], before: [], created: [], wishes: [] })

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
    name: 'merge_notes',
    description: 'Merge notes into one new note, oldest first, keeping all text, checklist items (ticks kept, repeats once), images and other attachments, and tags. The originals go to the trash (their history stays) unless keep_originals. The user approves it first.',
    parameters: {
      type: 'object',
      properties: {
        ids: { ...IDS, description: 'Two or more note ids to merge' },
        title: { type: 'string', description: 'Title of the merged note; defaults to the first note\'s title' },
        keep_originals: { type: 'boolean', description: 'Keep the original notes instead of moving them to the trash' },
      },
      required: ['ids'],
    },
  },
  {
    name: 'split_note',
    description: 'Split one note into several new notes. Read it with get_note first. Each part gets its own title and text and/or checklist items (an item that matches one in the note keeps its tick), and attachments by their position in get_note\'s attachments list (attachments not given to any part go to the first part). New notes keep the tags and color. The original goes to the trash (its history stays) unless keep_original. The user approves it first.',
    parameters: {
      type: 'object',
      properties: {
        id: STR,
        parts: {
          type: 'array',
          description: 'Two or more new notes',
          items: {
            type: 'object',
            properties: {
              title: STR,
              body: { type: 'string', description: 'Text of this part' },
              items: STRS('Checklist items of this part; makes it a checklist'),
              attachments: { type: 'array', items: { type: 'integer' }, description: '0-based positions in the note\'s attachments list' },
            },
          },
        },
        keep_original: { type: 'boolean', description: 'Keep the original note instead of moving it to the trash' },
      },
      required: ['id', 'parts'],
    },
  },
  {
    name: 'move_items',
    description: 'Move checklist items, a passage of text and/or attachments from one note to another, keeping ticks and files. The user approves it first.',
    parameters: {
      type: 'object',
      properties: {
        from: { ...STR, description: 'Id of the note to take them from' },
        to: { ...STR, description: 'Id of the note to put them in' },
        items: STRS('Move the checklist items whose text contains these words'),
        text: { type: 'string', description: 'A passage copied exactly from the source note\'s text; it is cut there and added at the end of the other note' },
        attachments: { type: 'array', items: { type: 'integer' }, description: '0-based positions in the source note\'s attachments list' },
      },
      required: ['from', 'to'],
    },
  },
  {
    name: 'plan_steps',
    description: 'Before a request with several steps or bulk changes, or one you can only partly do with your tools, show the user your plan: each step marked doable or not. The user picks Run the doable steps or Cancel. Steps you can\'t do go on the app\'s AI wish list. Give a workaround where there is a close alternative you can do (it then counts as a doable step).',
    parameters: {
      type: 'object',
      properties: {
        steps: {
          type: 'array',
          items: {
            type: 'object',
            properties: {
              step: { type: 'string', description: 'What the step does, in a few plain words' },
              doable: { type: 'boolean', description: 'true if your tools can do it' },
              why_not: { type: 'string', description: 'For a step you can\'t do: one plain line on what the app can\'t do' },
              workaround: { type: 'string', description: 'For a step you can\'t do: a close alternative you can do instead' },
            },
            required: ['step', 'doable'],
          },
        },
      },
      required: ['steps'],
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
  const locked = scoped.filter((n) => hidden(port, n)).length
  let list = scoped.filter((n) => !hidden(port, n))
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
/** A private note the AI can't use now. */
export const hidden = (port: NotesPort, n: Note) => isPrivate(n) && !port.canUsePrivate?.(n)
const phrase = (q: string) => (q ? [q.toLowerCase()] : [])

function readable(port: NotesPort, id: unknown): Note | string {
  const n = port.notes().find((x) => x.id === String(id ?? ''))
  if (!n) return 'No note has that id. Search for it first.'
  if (hidden(port, n)) return 'That note is locked and private; it can\'t be read or changed here.'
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

const DECLINED = { declined: true, message: 'The user said no, so nothing changed. Don\'t try again or another way unless they ask.' }
const askWith = (confirm: Confirm | undefined, fx: TurnEffects, a: Approval) => (confirm && !fx.planApproved ? confirm(a) : Promise.resolve(true))
const byCreated = (x: { createdAt: number }, y: { createdAt: number }) => x.createdAt - y.createdAt
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const short = (t: string, max = 80) => { const s = t.replace(/\s+/g, ' ').trim(); return s.length > max ? s.slice(0, max - 1) + '…' : s }
const normal = (t: string) => t.toLowerCase().replace(/\s+/g, ' ').trim()

/** Checklist items for [texts]; one that matches an item of [source] keeps its tick and indent. */
function itemsFrom(texts: string[], source: ChecklistItem[]): ChecklistItem[] {
  const unused = [...source]
  return texts.map((text, i) => {
    const at = unused.findIndex((c) => normal(c.text) === normal(text))
    const match = at >= 0 ? unused.splice(at, 1)[0] : undefined
    return newChecklistItem(text, { sortOrder: i, isChecked: match?.isChecked ?? false, indentLevel: match?.indentLevel ?? 0 })
  })
}
/** Valid, distinct 0-based attachment positions. */
function positions(v: unknown, count: number, taken = new Set<number>()): number[] {
  const out: number[] = []
  for (const x of Array.isArray(v) ? v : []) {
    const i = Number(x)
    if (Number.isInteger(i) && i >= 0 && i < count && !taken.has(i)) { taken.add(i); out.push(i) }
  }
  return out
}
async function trashOriginal(fx: TurnEffects, n: Note, port: NotesPort, label: string) {
  await remember(fx, n, port, true)
  await port.save({ ...n, isTrashed: true, isPinned: false, trashedAt: Date.now() }, label)
}

/** Runs one tool call; the result goes back to the model. Errors come back as { error }. */
export async function runTool(call: ToolCall, port: NotesPort, fx: TurnEffects, confirm?: Confirm): Promise<unknown> {
  const a = call.args ?? {}
  try {
    switch (call.name) {
      case 'plan_steps': {
        const raw = (Array.isArray(a.steps) ? a.steps : []).filter((p): p is Record<string, unknown> => !!p && typeof p === 'object')
        const steps = raw.map((p) => ({ step: str(p.step)?.trim() ?? '', doable: p.doable === true, why: str(p.why_not)?.trim() ?? '', workaround: str(p.workaround)?.trim() ?? '' })).filter((p) => p.step)
        if (!steps.length) return { error: 'Give the steps.' }
        const cant = steps.filter((p) => !p.doable)
        for (const p of cant) if (!fx.wishes.includes(p.step)) fx.wishes.push(p.step)
        const runnable = steps.filter((p) => p.doable || p.workaround)
        const lines = steps.map((p) => p.doable ? `✓ ${p.step}` : `✗ ${p.step}${p.why ? ` (${p.why})` : ''}${p.workaround ? `. Instead: ${p.workaround}` : ''}`)
        if (!runnable.length) return { approved: false, message: 'None of these steps can be done. Tell the user in one plain line what the app can\'t do yet; it is on their AI wish list.', wish_list: cant.map((p) => p.step) }
        const ok = confirm ? await confirm({ kind: 'plan', title: cant.length ? `I can do ${runnable.length} of ${steps.length} steps` : `Plan: ${plural(steps.length, 'step')}`, lines }) : true
        if (!ok) return DECLINED
        fx.planApproved = true
        return {
          approved: true,
          do_now: runnable.map((p) => (p.doable ? p.step : p.workaround)),
          ...(cant.length ? { skip: cant.filter((p) => !p.workaround).map((p) => p.step), message: 'Do only do_now. In your reply say in one plain line which steps were skipped and that they are on the AI wish list.' } : {}),
        }
      }
      case 'merge_notes': {
        const ids = [...new Set(strs(a.ids))]
        if (ids.length < 2) return { error: 'Give two or more note ids.' }
        const notes: Note[] = []
        for (const id of ids) {
          const n = readable(port, id)
          if (typeof n === 'string') return { error: `${id}: ${n}` }
          if (n.isTrashed) return { error: `${quote(n)} is in the trash. Restore it first.` }
          notes.push(n)
        }
        if (notes.some((n) => n.sensitiveKey)) return { error: 'Notes with their own password can\'t be merged. Move items between them instead.' }
        notes.sort(byCreated)
        const t = str(a.title)?.trim() || notes.find((n) => n.title.trim())?.title.trim() || ''
        const locked = notes.some((n) => n.isLocked)
        const keep = a.keep_originals === true
        const ok = await askWith(confirm, fx, {
          title: `Merge ${notes.length} notes into “${t || 'Untitled'}”?`,
          lines: [...notes.map(quote), keep ? 'The originals are kept.' : 'The originals go to the trash.'],
        })
        if (!ok) return DECLINED
        const c = combine(notes, t)
        const attachments = await port.copyAttachments(notes.flatMap((n) => n.attachments).sort(byCreated))
        const merged = await port.create({
          title: t, body: c.body, noteType: c.noteType, colorKey: notes[0].colorKey, tagIds: c.tagIds,
          checklist: c.checklist.map((x, i) => newChecklistItem(x.text, { isChecked: x.isChecked, indentLevel: x.indentLevel, sortOrder: i })),
          attachments, isLocked: locked,
        }, `Merged ${notes.length} notes by AI`)
        fx.created.push(merged.id)
        addSource(fx, merged.id)
        if (!keep) for (const n of notes) await trashOriginal(fx, n, port, 'Merged by AI')
        fx.actions.push(`Merged ${notes.length} notes into ${quote(merged)}${keep ? '' : '; the originals are in the trash'}`)
        return { merged: detail(merged, port), originals: keep ? 'kept' : 'moved to trash' }
      }
      case 'split_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        if (n.isTrashed) return { error: 'That note is in the trash. Restore it first.' }
        if (n.sensitiveKey) return { error: 'A note with its own password can\'t be split. Move items out of it instead.' }
        const keep = a.keep_original === true
        const raw = (Array.isArray(a.parts) ? a.parts : []).filter((p): p is Record<string, unknown> => !!p && typeof p === 'object')
        if (raw.length < (keep ? 1 : 2)) return { error: 'Give two or more parts.' }
        const taken = new Set<number>()
        const parts = raw.map((p) => ({ title: str(p.title)?.trim() ?? '', body: str(p.body) ?? '', items: strs(p.items), atts: positions(p.attachments, n.attachments.length, taken) }))
        if (parts.some((p) => !p.title && !p.body.trim() && !p.items.length && !p.atts.length)) return { error: 'Every part needs a title, body, items or attachments.' }
        n.attachments.forEach((_, i) => { if (!taken.has(i)) parts[0].atts.push(i) })
        const ok = await askWith(confirm, fx, {
          title: `Split ${quote(n)} into ${plural(parts.length, 'note')}?`,
          lines: [...parts.map((p) => `“${p.title || short(p.body || p.items[0] || 'Untitled', 60)}”${p.items.length ? ` · ${plural(p.items.length, 'item')}` : ''}${p.atts.length ? ` · ${plural(p.atts.length, 'attachment')}` : ''}`), keep ? 'The original is kept.' : 'The original goes to the trash.'],
        })
        if (!ok) return DECLINED
        const source = sortedChecklist(n)
        const made: Note[] = []
        for (const p of parts) {
          const attachments = await port.copyAttachments(p.atts.sort((x, y) => x - y).map((i) => n.attachments[i]))
          const part = await port.create({
            title: p.title, body: p.body, noteType: p.items.length ? 'CHECKLIST' : 'TEXT',
            checklist: itemsFrom(p.items, source), tagIds: [...n.tagIds], colorKey: n.colorKey, attachments, isLocked: n.isLocked,
          }, `Split from “${title(n)}” by AI`)
          fx.created.push(part.id)
          addSource(fx, part.id)
          made.push(part)
        }
        if (!keep) await trashOriginal(fx, n, port, 'Split by AI')
        fx.actions.push(`Split ${quote(n)} into ${made.map(quote).join(', ')}${keep ? '' : '; the original is in the trash'}`)
        return { created: made.map((m) => summary(m, port)), original: keep ? 'kept' : 'moved to trash' }
      }
      case 'move_items': {
        const from = readable(port, a.from)
        if (typeof from === 'string') return { error: `from: ${from}` }
        const to = readable(port, a.to)
        if (typeof to === 'string') return { error: `to: ${to}` }
        if (from.id === to.id) return { error: 'from and to are the same note.' }
        if (from.isTrashed || to.isTrashed) return { error: 'One of those notes is in the trash. Restore it first.' }
        const words = strs(a.items).map((w) => w.toLowerCase())
        const fromItems = sortedChecklist(from)
        const moving = fromItems.filter((c) => words.some((w) => c.text.toLowerCase().includes(w)))
        if (words.length && !moving.length) return { error: 'No checklist item in that note contains those words.' }
        const text = str(a.text)?.trim() ?? ''
        if (text && !from.body.includes(text)) return { error: 'That text isn\'t in the note word for word. Copy it exactly from get_note.' }
        const atts = positions(a.attachments, from.attachments.length)
        if (!moving.length && !text && !atts.length) return { error: 'Give items, text or attachments to move.' }
        const what = [moving.length ? plural(moving.length, 'item') : '', text ? `the text “${short(text, 60)}”` : '', atts.length ? plural(atts.length, 'attachment') : ''].filter(Boolean)
        const ok = await askWith(confirm, fx, {
          title: `Move ${what.join(', ')} from ${quote(from)} to ${quote(to)}?`,
          lines: [...moving.slice(0, 8).map((c) => `${c.isChecked ? '☑' : '☐'} ${c.text}`), ...(moving.length > 8 ? [`…and ${moving.length - 8} more`] : [])],
        })
        if (!ok) return DECLINED
        await remember(fx, from, port, true)
        await remember(fx, to, port, true)
        const movedIds = new Set(moving.map((c) => c.id))
        const movedAtts = atts.map((i) => from.attachments[i])
        const nextFrom: Note = {
          ...from,
          checklist: fromItems.filter((c) => !movedIds.has(c.id)).map((c, i) => ({ ...c, sortOrder: i })),
          body: text ? from.body.replace(text, '').replace(/\n{3,}/g, '\n\n').trim() : from.body,
          attachments: from.attachments.filter((x) => !movedAtts.includes(x)),
        }
        const toItems = sortedChecklist(to).map((c) => ({ ...c }))
        let body = to.body
        const addText = (t: string) => { body = body.trim() ? `${body.replace(/\s+$/, '')}\n\n${t}` : t }
        if (moving.length && to.noteType === 'CHECKLIST') {
          moving.forEach((c, i) => toItems.push(newChecklistItem(c.text, { isChecked: c.isChecked, indentLevel: c.indentLevel, sortOrder: toItems.length + i })))
        } else if (moving.length) addText(moving.map((c) => `${'  '.repeat(c.indentLevel)}- [${c.isChecked ? 'x' : ' '}] ${c.text}`).join('\n'))
        if (text) addText(text)
        const nextTo: Note = { ...to, body, checklist: toItems.map((c, i) => ({ ...c, sortOrder: i })), attachments: [...to.attachments, ...movedAtts] }
        await port.save(nextFrom, 'Moved out by AI')
        await port.save(nextTo, 'Moved in by AI')
        addSource(fx, to.id)
        addSource(fx, from.id)
        fx.actions.push(`Moved ${what.join(', ')} from ${quote(from)} to ${quote(to)}`)
        return { moved: { items: moving.length, text: !!text, attachments: movedAtts.length }, from: detail(nextFrom, port), to: detail(nextTo, port) }
      }
      case 'search_notes': return searchNotes(port, a)
      case 'get_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        return detail(n, port)
      }
      case 'list_tags': {
        const notes = port.notes().filter((n) => !n.isTrashed && !hidden(port, n))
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
