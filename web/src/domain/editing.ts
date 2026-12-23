// Writing and navigation helpers shared by the editor, the notes list and Settings, kept in step
// with com.example.domain.Editing (Android): find and replace, Markdown tables, the note outline,
// recent notes and pins inside a tag.
import type { Note } from '../model'
import { fromMarkdown, parseInlineSpans } from './richMarkdown'

// ---------------- Find and replace ----------------
export interface FindOptions {
  caseSensitive?: boolean
  wholeWord?: boolean
}

function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/** A global regular expression for [query], or null when the query is empty. */
export function findRegex(query: string, opts: FindOptions = {}): RegExp | null {
  if (!query) return null
  const core = escapeRegExp(query)
  const body = opts.wholeWord ? `(?<![\\p{L}\\p{N}_])${core}(?![\\p{L}\\p{N}_])` : core
  return new RegExp(body, `gu${opts.caseSensitive ? '' : 'i'}`)
}

/** Where [query] occurs in [text]: start offsets and lengths. */
export function findMatches(text: string, query: string, opts: FindOptions = {}): { start: number; end: number }[] {
  const re = findRegex(query, opts)
  if (!re) return []
  return [...text.matchAll(re)].map((m) => ({ start: m.index, end: m.index + m[0].length }))
}

/** Replaces every match; the replacement is literal (no $1 patterns). */
export function replaceAllIn(text: string, query: string, replacement: string, opts: FindOptions = {}): { text: string; count: number } {
  const re = findRegex(query, opts)
  if (!re) return { text, count: 0 }
  let count = 0
  const out = text.replace(re, () => { count++; return replacement })
  return { text: out, count }
}

/** Replaces the match that starts at [start] (and only that one). */
export function replaceOneAt(text: string, start: number, query: string, replacement: string, opts: FindOptions = {}): string {
  const m = findMatches(text, query, opts).find((x) => x.start === start)
  if (!m) return text
  return text.slice(0, m.start) + replacement + text.slice(m.end)
}

/** How often [query] occurs in a note's title, text and list items. */
export function countInNote(n: Note, query: string, opts: FindOptions = {}): number {
  return [n.title, n.body, ...n.checklist.map((c) => c.text)].reduce((sum, t) => sum + findMatches(t, query, opts).length, 0)
}

/** Rendered plain-text fragments for a Markdown body in exact visual order (for READ & Rich Text find counts). */
export function renderedMarkdownTexts(body: string): string[] {
  if (!body.trim()) return []
  const blocks = fromMarkdown(body).filter((b) => !(b.type === 'PARAGRAPH' && !b.spans.map((s) => s.text).join('').trim()))
  const out: string[] = []
  for (const b of blocks) {
    if (b.type === 'DIVIDER') continue
    if (b.type === 'TABLE') {
      for (const row of b.rows) {
        for (const cell of row) {
          out.push(parseInlineSpans(cell).map((s) => s.text).join(''))
        }
      }
    } else {
      out.push(b.spans.map((s) => s.text).join(''))
    }
  }
  return out
}

export interface NoteFieldMatch {
  section: 'title' | 'body' | 'checklist'
  itemId?: string
  start: number
  end: number
  globalIndex: number
}

/** Deterministic match list across Title -> Body -> Checklist items. */
export function findInNoteFields(
  title: string,
  body: string,
  checklist: { id: string; text: string }[],
  query: string,
  opts: FindOptions = {},
): NoteFieldMatch[] {
  if (!query) return []
  const out: NoteFieldMatch[] = []
  let idx = 0
  for (const m of findMatches(title, query, opts)) out.push({ section: 'title', start: m.start, end: m.end, globalIndex: idx++ })
  for (const m of findMatches(body, query, opts)) out.push({ section: 'body', start: m.start, end: m.end, globalIndex: idx++ })
  for (const it of checklist) {
    for (const m of findMatches(it.text, query, opts)) out.push({ section: 'checklist', itemId: it.id, start: m.start, end: m.end, globalIndex: idx++ })
  }
  return out
}

/** The note with every match replaced in its title, text and list items. */
export function replaceInNote(n: Note, query: string, replacement: string, opts: FindOptions = {}): { note: Note; count: number } {
  let count = 0
  const r = (t: string) => { const x = replaceAllIn(t, query, replacement, opts); count += x.count; return x.text }
  const note = { ...n, title: r(n.title), body: r(n.body), checklist: n.checklist.map((c) => ({ ...c, text: r(c.text) })) }
  return { note, count }
}

// ---------------- Tables ----------------
export interface TableBlock {
  /** First and last line (inclusive) of the table in the note text. */
  startLine: number
  endLine: number
  /** Header row first; every row has the same number of cells. */
  rows: string[][]
}

const ROW = /^\s*\|.*\|\s*$/
const DIVIDER = /^\s*\|(\s*:?-{3,}:?\s*\|)+\s*$/

export function splitRow(line: string): string[] {
  const inner = line.trim().replace(/^\|/, '').replace(/\|$/, '')
  const cells: string[] = []
  let cur = ''
  for (let i = 0; i < inner.length; i++) {
    const ch = inner[i]
    if (ch === '\\' && inner[i + 1] === '|') { cur += '|'; i++ }
    else if (ch === '|') { cells.push(cur.trim()); cur = '' }
    else cur += ch
  }
  cells.push(cur.trim())
  return cells
}

/** Every Markdown table (a header row, a |---| divider, then rows) in [body]. */
export function findTables(body: string): TableBlock[] {
  const lines = body.split('\n')
  const out: TableBlock[] = []
  let inCode = false
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].trim().startsWith('```')) { inCode = !inCode; continue }
    if (inCode) continue
    if (!ROW.test(lines[i]) || i + 1 >= lines.length || !DIVIDER.test(lines[i + 1])) continue
    const rows = [splitRow(lines[i])]
    let j = i + 2
    while (j < lines.length && ROW.test(lines[j]) && !DIVIDER.test(lines[j])) rows.push(splitRow(lines[j++]))
    const width = Math.max(...rows.map((r) => r.length))
    out.push({ startLine: i, endLine: j - 1, rows: rows.map((r) => [...r, ...Array(width - r.length).fill('')]) })
    i = j - 1
  }
  return out
}

const cell = (s: string) => s.replace(/\|/g, '\\|').replace(/\n/g, ' ').trim()

/** Markdown for a table whose first row is the header. Columns are padded so it reads well as text too. */
export function tableToMarkdown(rows: string[][]): string {
  if (!rows.length) return ''
  const width = Math.max(1, ...rows.map((r) => r.length))
  const norm = rows.map((r) => Array.from({ length: width }, (_, i) => cell(r[i] ?? '')))
  const widths = Array.from({ length: width }, (_, i) => Math.max(3, ...norm.map((r) => r[i].length)))
  const line = (r: string[]) => `| ${r.map((c, i) => c.padEnd(widths[i])).join(' | ')} |`
  return [line(norm[0]), `| ${widths.map((w) => '-'.repeat(w)).join(' | ')} |`, ...norm.slice(1).map(line)].join('\n')
}

/** A new empty table with headers "Column 1…n". */
export function blankTable(rowCount: number, colCount: number): string[][] {
  const cols = Math.max(1, Math.min(8, colCount))
  const header = Array.from({ length: cols }, (_, i) => `Column ${i + 1}`)
  return [header, ...Array.from({ length: Math.max(1, Math.min(30, rowCount)) }, () => Array(cols).fill(''))]
}

/** Replaces the table at [t] in [body] with [rows] (or removes it when rows is empty). */
export function replaceTable(body: string, t: TableBlock, rows: string[][]): string {
  const lines = body.split('\n')
  const md = rows.length ? tableToMarkdown(rows).split('\n') : []
  lines.splice(t.startLine, t.endLine - t.startLine + 1, ...md)
  return lines.join('\n')
}

/** Inserts a table at character offset [at], on lines of its own. */
export function insertTable(body: string, at: number, rows: string[][]): { body: string; cursor: number } {
  const before = body.slice(0, at)
  const after = body.slice(at)
  const pre = before === '' || before.endsWith('\n\n') ? '' : before.endsWith('\n') ? '\n' : '\n\n'
  const post = after === '' || after.startsWith('\n\n') ? '' : after.startsWith('\n') ? '\n' : '\n\n'
  const md = tableToMarkdown(rows)
  return { body: before + pre + md + post + after, cursor: (before + pre + md).length }
}

// ---------------- Code blocks ----------------
/** Wraps the selection (or a placeholder) in a fenced code block on lines of its own. */
export function insertCodeBlock(body: string, a: number, b: number, lang = ''): { body: string; selStart: number; selEnd: number } {
  const sel = body.slice(a, b) || 'code'
  const before = body.slice(0, a)
  const after = body.slice(b)
  const pre = before === '' || before.endsWith('\n') ? '' : '\n'
  const post = after === '' || after.startsWith('\n') ? '' : '\n'
  const open = `${pre}\`\`\`${lang}\n`
  const out = before + open + sel + '\n```' + post + after
  return { body: out, selStart: before.length + open.length, selEnd: before.length + open.length + sel.length }
}

// ---------------- Outline ----------------
export interface OutlineEntry { level: number; text: string; line: number; offset: number }

/** The Markdown headings (# to ######) of a note, outside code blocks, with their line and offset. */
export function outline(body: string): OutlineEntry[] {
  const out: OutlineEntry[] = []
  let inCode = false
  let offset = 0
  body.split('\n').forEach((l, i) => {
    const t = l.trim()
    if (t.startsWith('```')) inCode = !inCode
    else if (!inCode) {
      const m = /^(#{1,6})\s+(.+?)\s*#*\s*$/.exec(t)
      if (m) out.push({ level: m[1].length, text: m[2].replace(/[*_`]/g, ''), line: i, offset })
    }
    offset += l.length + 1
  })
  return out
}

// ---------------- Recent notes ----------------
/** The last [limit] notes opened or edited here, newest first (not trashed). */
export function recentNotes(notes: Note[], limit = 10): Note[] {
  return notes
    .filter((n) => !n.isTrashed && Math.max(n.lastOpenedAt, n.updatedAt) > 0)
    .sort((a, b) => Math.max(b.lastOpenedAt, b.updatedAt) - Math.max(a.lastOpenedAt, a.updatedAt))
    .slice(0, limit)
}

// ---------------- Pin within a tag ----------------
export function isPinnedInTag(n: Note, tagId: string): boolean {
  return (n.pinnedInTags ?? []).includes(tagId)
}

export function togglePinInTag(n: Note, tagId: string): string[] {
  const cur = n.pinnedInTags ?? []
  return cur.includes(tagId) ? cur.filter((t) => t !== tagId) : [...cur, tagId]
}

// ---------------- Spell check and capitalisation ----------------
/** Capitalises the first letter of each sentence that was just typed (used on hardware keyboards, where browsers don't). */
export function autoCapitalize(prev: string, next: string): string {
  if (next.length !== prev.length + 1) return next
  let i = 0
  while (i < prev.length && prev[i] === next[i]) i++
  const ch = next[i]
  if (!/\p{Ll}/u.test(ch)) return next
  const before = next.slice(0, i)
  if (before.trim() === '' || /(^|[.!?]\s+|\n\s*)$/.test(before) && !/\b(e\.g|i\.e|etc|vs|mr|mrs|dr|st)\.\s+$/i.test(before) && !/https?:\/\/\S*$/.test(before)) {
    return before + ch.toUpperCase() + next.slice(i + 1)
  }
  return next
}
