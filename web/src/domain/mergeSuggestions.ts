// Port of com.example.domain.MergeSuggestions: groups of notes that belong together and could
// become one note, because they share an identifier (an Aadhaar or PAN number, an account number,
// an email address), a distinctive word in their titles, or a small tag. Unlike the duplicate
// finder, the notes don't need to say the same thing. Locked, sensitive, archived and trashed
// notes are never suggested.
import { isPrivate, sortedChecklist, type Note, type Tag } from '../model'
import { normalizeWords } from './notes'

export type Kind = 'IDENTIFIER' | 'TITLE_WORD' | 'TAG'
export interface Suggestion {
  kind: Kind
  /** What they share, e.g. "Aadhaar" or "PAN ABCDE1234F". */
  label: string
  /** Why they are grouped, e.g. "All have “aadhaar” in the title". */
  reason: string
  /** Oldest first, the order their content is merged in. */
  notes: Note[]
  /** Pre-filled title for the merged note. */
  defaultTitle: string
}

export const MAX_GROUP_SIZE = 8
const KIND_ORDER: Kind[] = ['IDENTIFIER', 'TITLE_WORD', 'TAG']

const STOP_WORDS = new Set([
  'the', 'and', 'for', 'with', 'from', 'that', 'this', 'your', 'note', 'notes', 'list', 'todo', 'to-do',
  'things', 'stuff', 'about', 'into', 'copy', 'new', 'old', 'my', 'our', 'items', 'untitled', 'info',
  'details', 'misc', 'random', 'ideas', 'idea', 'draft', 'meeting', 'call', 'week', 'today', 'tomorrow',
])

const isDigit = (c: string) => c >= '0' && c <= '9'

/** Identifiers in [text]: label (shown) to key (compared). */
export function identifiers(text: string): Map<string, string> {
  const found = new Map<string, string>()
  for (const m of text.matchAll(/(?<!\d)(\d{4})[ -]?(\d{4})[ -]?(\d{4})(?!\d)/g)) {
    found.set(`Aadhaar ${m[1]} ${m[2]} ${m[3]}`, `num:${m[1]}${m[2]}${m[3]}`)
  }
  for (const m of text.matchAll(/(?<![A-Za-z0-9])([A-Za-z]{5}\d{4}[A-Za-z])(?![A-Za-z0-9])/g)) {
    // A PAN is 5 capital letters, 4 digits, 1 letter; skip words that happen to fit, like "hello1234x".
    if (/^[A-Z]{5}$/.test(m[1].slice(0, 5))) found.set(`PAN ${m[1].toUpperCase()}`, `pan:${m[1].toUpperCase()}`)
  }
  const values = () => new Set(found.values())
  for (const m of text.matchAll(/(?<![\d-])\d[\d -]{7,22}\d(?![\d-])/g)) {
    const digits = [...m[0]].filter(isDigit).join('')
    if (digits.length >= 9 && digits.length <= 20 && !values().has(`num:${digits}`) && new Set(digits).size > 2) {
      found.set(`Number ${m[0].trim()}`, `num:${digits}`)
    }
  }
  for (const m of text.matchAll(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g)) {
    found.set(m[0].toLowerCase(), `mail:${m[0].toLowerCase()}`)
  }
  return found
}

const fullText = (n: Note) => [n.title, n.body, ...n.checklist.map((c) => c.text)].join('\n')

function titleWords(title: string): string[] {
  return [...new Set(normalizeWords(title).split(' ').filter((w) => w.length >= 4 && !STOP_WORDS.has(w) && ![...w].every(isDigit)))]
}

const byCreated = (a: Note, b: Note) => a.createdAt - b.createdAt
const capitalize = (w: string) => (w ? w[0].toLocaleUpperCase() + w.slice(1) : w)

/** The word as written in the titles, e.g. "Aadhaar" rather than "aadhaar". */
function displayWord(word: string, titles: string[]): string {
  for (const t of titles) {
    const hit = (t.match(/[\p{L}\p{N}]+/gu) ?? []).find((w) => w.toLowerCase() === word)
    if (hit) return capitalize(hit)
  }
  return capitalize(word)
}

export function suggest(notes: Note[], tags: Tag[]): Suggestion[] {
  const pool = notes.filter((n) => !n.isTrashed && !n.isArchived && !isPrivate(n))
  if (pool.length < 2) return []
  const out: Suggestion[] = []

  // 1. Shared identifiers: the strongest sign that notes are about the same thing.
  const byId = new Map<string, { label: string; group: Note[] }>()
  for (const n of pool) {
    for (const [label, key] of identifiers(fullText(n))) {
      const e = byId.get(key) ?? { label, group: [] }
      if (!e.group.includes(n)) e.group.push(n)
      byId.set(key, e)
    }
  }
  for (const { label, group } of byId.values()) {
    if (group.length < 2 || group.length > MAX_GROUP_SIZE) continue
    const ordered = [...group].sort(byCreated)
    out.push({ kind: 'IDENTIFIER', label, reason: `All mention ${label}`, notes: ordered, defaultTitle: ordered.find((n) => n.title.trim())?.title ?? label })
  }

  // 2. A distinctive word in several titles. Words in a quarter of all notes are too common.
  const tooCommon = Math.max(MAX_GROUP_SIZE, Math.floor(pool.length / 4))
  const byWord = new Map<string, Note[]>()
  for (const n of pool) for (const w of titleWords(n.title)) byWord.set(w, [...(byWord.get(w) ?? []), n])
  for (const [word, group] of byWord) {
    if (group.length < 2 || group.length > Math.min(MAX_GROUP_SIZE, tooCommon)) continue
    const ordered = [...group].sort(byCreated)
    const shown = displayWord(word, ordered.map((n) => n.title))
    out.push({ kind: 'TITLE_WORD', label: shown, reason: `All have “${shown}” in the title`, notes: ordered, defaultTitle: shown })
  }

  // 3. A small tag: its notes may read better as one.
  const tagById = new Map(tags.map((t) => [t.id, t]))
  const byTag = new Map<string, Note[]>()
  for (const n of pool) for (const t of n.tagIds) if (tagById.has(t)) byTag.set(t, [...(byTag.get(t) ?? []), n])
  for (const [id, group] of byTag) {
    if (group.length < 2 || group.length > Math.min(5, MAX_GROUP_SIZE)) continue
    const name = tagById.get(id)!.name
    const leaf = name.split('/').pop()!
    out.push({ kind: 'TAG', label: `#${leaf}`, reason: `All tagged #${name}`, notes: [...group].sort(byCreated), defaultTitle: capitalize(leaf) })
  }

  // The same set of notes is suggested once, for its strongest reason.
  out.sort((a, b) => KIND_ORDER.indexOf(a.kind) - KIND_ORDER.indexOf(b.kind) || b.notes.length - a.notes.length)
  const seen = new Set<string>()
  return out.filter((s) => {
    const key = s.notes.map((n) => n.id).sort().join(',')
    if (seen.has(key)) return false
    seen.add(key)
    return true
  })
}

export interface Combined {
  noteType: 'TEXT' | 'CHECKLIST'
  body: string
  checklist: { text: string; isChecked: boolean; indentLevel: number }[]
  tagIds: string[]
}

/**
 * Puts [notes] together, oldest first, without dropping anything. Checklists merge into one
 * checklist (an item that appears twice is kept once); otherwise each note becomes a section of
 * the text, headed by its title, with its checklist items as Markdown tasks.
 */
export function combine(notes: Note[], mergedTitle: string): Combined {
  const ordered = [...notes].sort(byCreated)
  const tagIds = [...new Set(ordered.flatMap((n) => n.tagIds))]
  if (ordered.every((n) => n.noteType === 'CHECKLIST')) {
    const seen = new Set<string>()
    const checklist = ordered.flatMap((n) => sortedChecklist(n))
      .filter((c) => { const k = normalizeWords(c.text); if (seen.has(k)) return false; seen.add(k); return true })
      .map((c) => ({ text: c.text, isChecked: c.isChecked, indentLevel: c.indentLevel }))
    const body = ordered.map((n) => n.body.trim()).filter(Boolean).join('\n\n')
    return { noteType: 'CHECKLIST', body, checklist, tagIds }
  }
  const sections = ordered.map((n) => {
    const lines: string[] = []
    const title = n.title.trim()
    if (title && title.toLowerCase() !== mergedTitle.trim().toLowerCase()) lines.push(`**${title}**`)
    const body = n.body.replace(/^\n+|\n+$/g, '')
    if (body.trim()) lines.push(body)
    for (const c of sortedChecklist(n)) lines.push(`${'  '.repeat(c.indentLevel)}- [${c.isChecked ? 'x' : ' '}] ${c.text}`)
    return lines.join('\n')
  }).filter(Boolean)
  return { noteType: 'TEXT', body: sections.join('\n\n'), checklist: [], tagIds }
}
