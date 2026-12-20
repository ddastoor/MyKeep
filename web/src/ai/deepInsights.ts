// ✨ Deeper insights: the AI version of a note's Insights panel, run only when the user taps the
// button. The model reads this note plus a short excerpt of the other notes and answers with notes
// related in meaning (not just shared words), tags, a one-line summary, and any dates and to-dos.
// Locked and sensitive notes are never sent, neither as the note nor as one of the others.
// Same prompt, JSON and rules on Android (AiDeepInsights.kt).
import { isPrivate, type Note } from '../model'
import { callModel, type AiConfig } from './providers'
import { noteForPrompt } from './presets'
import { localIso } from './tools'

/** How many other notes the model gets to compare against, newest first. */
export const MAX_CANDIDATES = 60
/** How much of each other note it sees. */
export const SNIPPET_CHARS = 160

export interface DeepInsights {
  summary: string | null
  related: { noteId: string; why: string }[]
  tags: string[]
  dates: { what: string; at: string }[]
  todos: string[]
}

export interface Candidate { key: string; note: Note }

function oneLine(s: string): string { return s.replace(/\s+/g, ' ').trim() }

/** A short excerpt of a note: its text, then its list items, on one line. */
export function snippet(n: Note): string {
  const parts = [n.body, ...[...n.checklist].sort((a, b) => a.sortOrder - b.sortOrder).map((c) => c.text)]
  const s = oneLine(parts.join(' '))
  return s.length > SNIPPET_CHARS ? s.slice(0, SNIPPET_CHARS - 1) + '…' : s
}

/** Notes the model may compare against: live, not private, not this one, newest first. Keys are short (n1, n2…) so real ids never leave the device. */
export function candidates(note: Note, all: Note[]): Candidate[] {
  return all
    .filter((n) => n.id !== note.id && !n.isTrashed && !isPrivate(n) && (n.title.trim() || snippet(n)))
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .slice(0, MAX_CANDIDATES)
    .map((n, i) => ({ key: `n${i + 1}`, note: n }))
}

export const DEEP_FORMAT = 'Answer with one JSON object with these keys: ' +
  '"summary" (string, one sentence of at most 25 words saying what the note is about), ' +
  '"related" (array of up to 5 {"id": string, "why": string}: other notes truly related in meaning, by their id, with a few words on how; [] if none are), ' +
  '"tags" (array of 1 to 3 short tags for this note; prefer the user\'s existing tags), ' +
  '"dates" (array of {"what": string, "at": "YYYY-MM-DDTHH:MM"} for every date, deadline or appointment in the note; use 09:00 when no time is given; resolve words like "next Friday" against today; [] if none), ' +
  '"todos" (array of short strings, one per task or action item in the note that is not already ticked; [] if none).'

export function buildDeepPrompt(allTags: string[], now = Date.now()): string {
  return [
    'You find connections for one note in the user\'s notes app, MyKeep.',
    `Today is ${new Date(now).toLocaleDateString('en-US', { weekday: 'long' })} ${localIso(now).slice(0, 10)}.`,
    'Notes are related when they share a subject, trip, project, person, place or purpose, even if they use different words. Do not list a note only because it shares a common word.',
    `The user's existing tags: ${allTags.length ? allTags.slice(0, 80).join(', ') : '(none yet)'}.`,
    'Write the summary, reasons, dates and to-dos in the language the note is written in.',
    DEEP_FORMAT,
  ].join('\n')
}

export function buildDeepInput(noteText: string, cands: Candidate[]): string {
  const others = cands.map((c) => `${c.key} | ${oneLine(c.note.title) || '(untitled)'} | ${snippet(c.note)}`)
  return [
    'THIS NOTE', noteText, '',
    'OTHER NOTES (id | title | start of text)',
    ...(others.length ? others : ['(none)']),
  ].join('\n')
}

/** Reads the model's JSON, tolerating code fences and stray text; drops unknown ids and tags the note already has. */
export function parseDeep(raw: string, cands: Candidate[], noteTags: string[] = []): DeepInsights | null {
  let s = raw.trim()
  const fence = /```(?:json)?\s*([\s\S]*?)```/.exec(s)
  if (fence) s = fence[1].trim()
  const start = s.indexOf('{')
  const end = s.lastIndexOf('}')
  if (start < 0 || end <= start) return null
  let j: any
  try { j = JSON.parse(s.slice(start, end + 1)) } catch { return null }
  const str = (v: unknown) => (typeof v === 'string' ? v.trim() : typeof v === 'number' ? String(v) : '')
  const arr = (v: unknown): unknown[] => (Array.isArray(v) ? v : [])
  const byKey = new Map(cands.map((c) => [c.key, c.note.id]))
  const seen = new Set<string>()
  const related = arr(j.related).flatMap((r) => {
    const o = (r && typeof r === 'object' ? r : { id: r }) as { id?: unknown; why?: unknown }
    const id = byKey.get(str(o.id))
    if (!id || seen.has(id)) return []
    seen.add(id)
    return [{ noteId: id, why: str(o.why) }]
  }).slice(0, 5)
  const have = new Set(noteTags.map((t) => t.toLowerCase()))
  const tags = [...new Set(arr(j.tags).map((t) => str(t).replace(/^#/, '')).filter((t) => t && !have.has(t.toLowerCase())))].slice(0, 3)
  const dates = arr(j.dates).flatMap((d) => {
    if (!d || typeof d !== 'object') return []
    const o = d as { what?: unknown; at?: unknown }
    const at = str(o.at)
    return at ? [{ what: str(o.what), at }] : []
  })
  const todos = arr(j.todos).map((t) => str(t && typeof t === 'object' && 'text' in t ? (t as { text: unknown }).text : t)).filter(Boolean)
  const summary = str(j.summary) || null
  return { summary, related, tags, dates, todos }
}

export async function runDeepInsights(cfg: AiConfig, note: Note, all: Note[], noteTagPaths: string[], allTags: string[], signal?: AbortSignal): Promise<DeepInsights> {
  if (isPrivate(note)) throw new Error('Locked and sensitive notes are never sent to the AI.')
  const cands = candidates(note, all)
  const reply = await callModel(cfg, buildDeepPrompt(allTags), [{ role: 'user', text: buildDeepInput(noteForPrompt(note, noteTagPaths), cands) }], [], { json: true, signal })
  const r = parseDeep(reply.text, cands, noteTagPaths)
  if (!r) throw new Error('The AI sent back an answer MyKeep couldn\'t read. Try again.')
  return r
}

// ---------------- Cache ----------------
// Answers are kept in memory only, per note and its last edit, so closing and reopening the panel
// doesn't spend quota again. Cleared when the page reloads or the key locks.
const cache = new Map<string, { at: number; result: DeepInsights }>()
export function cached(note: Note): DeepInsights | null {
  const c = cache.get(note.id)
  return c && c.at === note.updatedAt ? c.result : null
}
export function remember(note: Note, result: DeepInsights) { cache.set(note.id, { at: note.updatedAt, result }) }
export function clearCache() { cache.clear() }
