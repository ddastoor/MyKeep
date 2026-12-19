// Time savers shared in behaviour with the Android app (domain/TimeSavers.kt): search date
// ranges and saved searches, quick-switcher ranking, paste-to-checklist, the daily note,
// snooze times and the read-aloud script. Keep the two files in step.
import { isPrivate, newChecklistItem, sortedChecklist, type ChecklistItem, type Note } from '../model'

// ---------------- Search date ranges and saved searches ----------------
export type DateRange = 'any' | 'today' | 'week' | 'month' | 'days30' | 'year'
export const DATE_RANGES: { id: DateRange; label: string }[] = [
  { id: 'any', label: 'Any time' }, { id: 'today', label: 'Today' }, { id: 'week', label: 'Last 7 days' },
  { id: 'month', label: 'This month' }, { id: 'days30', label: 'Last 30 days' }, { id: 'year', label: 'This year' },
]

/** Start of the range in local time, or null for "any time". Matched against a note's creation time. */
export function dateRangeStart(range: DateRange, now = Date.now()): number | null {
  const d = new Date(now)
  d.setHours(0, 0, 0, 0)
  switch (range) {
    case 'any': return null
    case 'today': return d.getTime()
    case 'week': d.setDate(d.getDate() - 6); return d.getTime()
    case 'days30': d.setDate(d.getDate() - 29); return d.getTime()
    case 'month': d.setDate(1); return d.getTime()
    case 'year': d.setMonth(0, 1); return d.getTime()
  }
}

export function inDateRange(n: Note, range: DateRange, now = Date.now()): boolean {
  const start = dateRangeStart(range, now)
  return start == null || n.createdAt >= start
}

export interface SavedSearch {
  id: string
  name: string
  query: string
  /** Type filter id ("all", "checklists", "images", …). */
  type: string
  color: string | null
  tagId: string | null
  date: DateRange
}

/** A name for a search that the user is about to save: "receipts · Images · This month". */
export function suggestSearchName(s: Omit<SavedSearch, 'id' | 'name'>, typeLabel: string, colorLabel: string | null, tagLabel: string | null): string {
  const parts = [
    s.query.trim() ? `“${s.query.trim()}”` : '',
    s.type !== 'all' ? typeLabel : '',
    colorLabel ?? '',
    tagLabel ?? '',
    s.date !== 'any' ? DATE_RANGES.find((r) => r.id === s.date)!.label : '',
  ].filter(Boolean)
  return parts.join(' · ').slice(0, 60) || 'My search'
}

// ---------------- Quick switcher ----------------
export interface SwitcherHit { note: Note; score: number }

function isSubsequence(needle: string, hay: string): boolean {
  let i = 0
  for (let j = 0; j < hay.length && i < needle.length; j++) if (hay[j] === needle[i]) i++
  return i === needle.length
}

/**
 * Ranks notes for the quick switcher. Every word typed must appear in the note (or, for one short
 * word, its letters in order in the title). Title matches beat body matches, and recently opened
 * notes come first among equals. Private notes match on their title only.
 */
export function rankForSwitcher(notes: Note[], query: string, now = Date.now(), limit = 20): SwitcherHit[] {
  const live = notes.filter((n) => !n.isTrashed)
  const q = query.trim().toLowerCase()
  if (!q) {
    return [...live]
      .sort((a, b) => (Math.max(b.lastOpenedAt, b.updatedAt) - Math.max(a.lastOpenedAt, a.updatedAt)))
      .slice(0, limit)
      .map((note) => ({ note, score: 0 }))
  }
  const tokens = q.split(/\s+/).filter(Boolean)
  const hits: SwitcherHit[] = []
  for (const n of live) {
    const title = n.title.toLowerCase()
    const text = isPrivate(n) ? '' : `${n.body}\n${n.checklist.map((c) => c.text).join('\n')}`.toLowerCase()
    let score = title === q ? 1000 : title.startsWith(q) ? 600 : title.includes(q) ? 400 : 0
    let ok = true
    for (const t of tokens) {
      if (new RegExp(`(^|[^\\p{L}\\p{N}])${escapeRe(t)}`, 'u').test(title)) score += 50
      else if (title.includes(t)) score += 30
      else if (text.includes(t)) score += 10
      else if (tokens.length === 1 && t.length >= 2 && isSubsequence(t, title)) score += 5
      else { ok = false; break }
    }
    if (!ok) continue
    if (now - n.lastOpenedAt < 7 * 86_400_000) score += 20
    if (n.isPinned) score += 5
    hits.push({ note: n, score })
  }
  return hits.sort((a, b) => b.score - a.score || b.note.updatedAt - a.note.updatedAt).slice(0, limit)
}

function escapeRe(s: string) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

// ---------------- Paste to checklist ----------------
export interface PastedItem { text: string; checked: boolean; indent: number }

const WHATSAPP_PREFIX = /^\[\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4},?\s+\d{1,2}:\d{2}(?::\d{2})?(?:\s?[APap]\.?[Mm]\.?)?]\s+[^:]{1,40}:\s+/
const CHECKED_MARK = /^(?:[-*+]\s+)?(?:\[[xX✓✔]]|☑|✅|✓|✔)\s*/
const UNCHECKED_MARK = /^(?:[-*+]\s+)?(?:\[\s?]|☐|□)\s*/
const BULLET = /^(?:[-*+•·◦▪▫‣–—]|\d{1,3}[.)]|[a-zA-Z][.)])\s+/

/**
 * Splits pasted text into checklist items, one per non-empty line. Understands Markdown tasks,
 * ☐/☑ boxes, bullets, numbering and WhatsApp's "[date, time] Name:" prefix. Returns null when
 * the text is a single line, so an ordinary paste stays ordinary.
 */
export function parsePastedChecklist(text: string): PastedItem[] | null {
  const lines = text.replace(/\r\n?/g, '\n').split('\n').filter((l) => l.trim())
  if (lines.length < 2) return null
  return lines.map((raw) => {
    const lead = /^[\t ]*/.exec(raw)![0]
    const width = [...lead].reduce((w, ch) => w + (ch === '\t' ? 4 : 1), 0)
    let line = raw.trim().replace(WHATSAPP_PREFIX, '')
    let checked = false
    if (CHECKED_MARK.test(line)) { checked = true; line = line.replace(CHECKED_MARK, '') }
    else if (UNCHECKED_MARK.test(line)) line = line.replace(UNCHECKED_MARK, '')
    else line = line.replace(BULLET, '')
    return { text: line.trim(), checked, indent: Math.min(2, Math.floor(width / 2)) }
  }).filter((i) => i.text)
}

// ---------------- Daily note ----------------
const DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat']
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
const pad = (n: number) => String(n).padStart(2, '0')

export function dailyKey(now = Date.now()): string {
  const d = new Date(now)
  return `daily:${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

export function dailyTitle(now = Date.now()): string {
  const d = new Date(now)
  return `Daily · ${DAYS[d.getDay()]}, ${d.getDate()} ${MONTHS[d.getMonth()]} ${d.getFullYear()}`
}

export function isDailyNote(n: Note): boolean {
  return !!n.sourceFingerprint?.startsWith('daily:')
}

/** Today's daily note, if it exists (and isn't in Trash). */
export function findTodaysDaily(notes: Note[], now = Date.now()): Note | null {
  const key = dailyKey(now)
  return notes.find((n) => n.sourceFingerprint === key && !n.isTrashed) ?? null
}

/** The latest earlier daily note, whose unticked items carry over. */
export function previousDaily(notes: Note[], now = Date.now()): Note | null {
  const key = dailyKey(now)
  return notes
    .filter((n) => isDailyNote(n) && !n.isTrashed && n.sourceFingerprint! < key)
    .sort((a, b) => (a.sourceFingerprint! < b.sourceFingerprint! ? 1 : -1))[0] ?? null
}

export function carryOverItems(prev: Note | null): ChecklistItem[] {
  if (!prev) return []
  return sortedChecklist(prev).filter((c) => !c.isChecked && c.text.trim())
    .map((c, i) => newChecklistItem(c.text, { indentLevel: c.indentLevel, sortOrder: i }))
}

// ---------------- Snooze ----------------
export type SnoozeId = '1h' | 'evening' | 'tomorrow'
export interface SnoozeOption { id: SnoozeId; label: string; at: number }

/** In 1 hour; this evening at 6 pm (until 5 pm); tomorrow at 9 am. */
export function snoozeOptions(now = Date.now()): SnoozeOption[] {
  const out: SnoozeOption[] = [{ id: '1h', label: 'In 1 hour', at: now + 3_600_000 }]
  const evening = new Date(now)
  evening.setHours(18, 0, 0, 0)
  if (new Date(now).getHours() < 17) out.push({ id: 'evening', label: 'This evening', at: evening.getTime() })
  const tomorrow = new Date(now)
  tomorrow.setDate(tomorrow.getDate() + 1)
  tomorrow.setHours(9, 0, 0, 0)
  out.push({ id: 'tomorrow', label: 'Tomorrow morning', at: tomorrow.getTime() })
  return out
}

export function snoozeTime(id: SnoozeId, now = Date.now()): number {
  const o = snoozeOptions(now).find((x) => x.id === id)
  if (o) return o.at
  // "This evening" after 5 pm: an hour from now, so the button still does something sensible.
  return now + 3_600_000
}

// ---------------- Read aloud ----------------
/** Markdown and link syntax that shouldn't be spoken. */
export function speakableText(md: string): string {
  return md
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/!\[([^\]]*)]\([^)]*\)/g, '$1')
    .replace(/\[([^\]]+)]\((?:[^)]*)\)/g, '$1')
    .replace(/\[\[([^\]]+)]]/g, '$1')
    .replace(/^\s*[-*+]\s+\[[xX]]\s+/gm, 'Done: ')
    .replace(/^\s*[-*+]\s+\[\s?]\s+/gm, '')
    .replace(/^\s{0,3}#{1,6}\s+/gm, '')
    .replace(/^\s*>\s?/gm, '')
    .replace(/^\s*(?:[-*+•]|\d+[.)])\s+/gm, '')
    .replace(/(\*\*|__|\*|_|~~|`)/g, '')
    .replace(/https?:\/\/\S+/g, 'link')
    .replace(/[ \t]+/g, ' ')
    .trim()
}

/** The note as short pieces to speak one after another (speech engines stall on very long text). */
export function readAloudChunks(n: Note, maxLen = 220): string[] {
  const parts: string[] = []
  if (n.title.trim()) parts.push(n.title.trim())
  for (const para of speakableText(n.body).split(/\n+/)) if (para.trim()) parts.push(para.trim())
  const items = sortedChecklist(n)
  const open = items.filter((c) => !c.isChecked && c.text.trim())
  const done = items.filter((c) => c.isChecked && c.text.trim())
  if (open.length) { parts.push(open.length === 1 ? '1 item to do.' : `${open.length} items to do.`); open.forEach((c) => parts.push(c.text.trim())) }
  if (done.length) { parts.push(done.length === 1 ? '1 item done.' : `${done.length} items done.`); done.forEach((c) => parts.push(c.text.trim())) }
  for (const a of n.attachments) if (a.type === 'VOICE' && a.transcript.trim()) parts.push(a.transcript.trim())
  return parts.flatMap((p) => splitLong(p, maxLen))
}

function splitLong(text: string, maxLen: number): string[] {
  if (text.length <= maxLen) return [text]
  const out: string[] = []
  let cur = ''
  for (const s of text.split(/(?<=[.!?;:])\s+/)) {
    if (cur && (cur + ' ' + s).length > maxLen) { out.push(cur); cur = '' }
    if (s.length > maxLen) {
      for (const w of s.split(' ')) {
        if (cur && (cur + ' ' + w).length > maxLen) { out.push(cur); cur = '' }
        cur = cur ? `${cur} ${w}` : w
      }
    } else cur = cur ? `${cur} ${s}` : s
  }
  if (cur) out.push(cur)
  return out
}
