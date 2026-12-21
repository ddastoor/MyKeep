// Pure bidirectional Rich-Text <-> Markdown document engine, mirrored 1:1 with
// com.example.domain.RichMarkdown. Canonical storage stays plain Markdown in Note.body.
import { blankTable, splitRow, tableToMarkdown } from './editing'

const TABLE_ROW_RE = /^\s*\|.*\|\s*$/
const TABLE_DIVIDER_RE = /^\s*\|(\s*:?-{3,}:?\s*\|)+\s*$/
const isTableRow = (line: string) => TABLE_ROW_RE.test(line)
const isTableDivider = (line: string) => TABLE_DIVIDER_RE.test(line)

export type BlockType =
  | 'PARAGRAPH'
  | 'H1' | 'H2' | 'H3' | 'H4' | 'H5' | 'H6'
  | 'BULLET'
  | 'NUMBERED'
  | 'TASK_OPEN'
  | 'TASK_DONE'
  | 'QUOTE'
  | 'CODE'
  | 'DIVIDER'
  | 'TABLE'

export type InlineMark = 'BOLD' | 'ITALIC' | 'UNDERLINE' | 'STRIKE' | 'HIGHLIGHT' | 'CODE'

export interface RichSpan {
  text: string
  marks: InlineMark[]
  linkUrl?: string | null
  noteLink?: string | null
}

export interface RichBlock {
  id: string
  type: BlockType
  spans: RichSpan[]
  indent: number
  language: string
  rows: string[][]
}

export const MAX_INDENT = 3

let blockSeq = 0
export function newBlockId(): string {
  blockSeq += 1
  return `blk_${Date.now().toString(36)}_${blockSeq}`
}

export function makeBlock(partial: Partial<RichBlock> = {}): RichBlock {
  return {
    id: partial.id ?? newBlockId(),
    type: partial.type ?? 'PARAGRAPH',
    spans: partial.spans ?? [],
    indent: partial.indent ?? 0,
    language: partial.language ?? '',
    rows: partial.rows ?? [],
  }
}

export const isHeading = (t: BlockType) => t === 'H1' || t === 'H2' || t === 'H3' || t === 'H4' || t === 'H5' || t === 'H6'
export const headingLevel = (t: BlockType) => (isHeading(t) ? Number(t.slice(1)) : 0)
export const isListLike = (t: BlockType) => t === 'BULLET' || t === 'NUMBERED' || t === 'TASK_OPEN' || t === 'TASK_DONE'
export const isTask = (t: BlockType) => t === 'TASK_OPEN' || t === 'TASK_DONE'
export const blockPlainText = (b: RichBlock) => b.spans.map((s) => s.text).join('')

const MARK_ORDER: InlineMark[] = ['BOLD', 'ITALIC', 'UNDERLINE', 'STRIKE', 'HIGHLIGHT', 'CODE']
const sortMarks = (marks: Iterable<InlineMark>): InlineMark[] => {
  const set = new Set(marks)
  return MARK_ORDER.filter((m) => set.has(m))
}
const sameMarks = (a: InlineMark[], b: InlineMark[]) => a.length === b.length && a.every((m, i) => m === b[i])

export function isSafeLinkUrl(url: string): boolean {
  const u = url.trim().toLowerCase()
  return (u.startsWith('https://') || u.startsWith('http://') || u.startsWith('mailto:')) && !/\s/.test(u)
}

export function normalizeSpans(spans: RichSpan[]): RichSpan[] {
  const out: RichSpan[] = []
  for (const raw of spans) {
    if (!raw.text) continue
    const s: RichSpan = {
      text: raw.text,
      marks: sortMarks(raw.marks),
      linkUrl: raw.linkUrl ?? null,
      noteLink: raw.noteLink ?? null,
    }
    const prev = out[out.length - 1]
    if (prev && sameMarks(prev.marks, s.marks) && prev.linkUrl === s.linkUrl && prev.noteLink === s.noteLink && !prev.noteLink) {
      prev.text += s.text
    } else {
      out.push(s)
    }
  }
  return out
}

// ------------------------------------------------------------------ Inline parser & serializer

const ESCAPABLE = new Set(['*', '_', '~', '`', '=', '<', '>', '[', ']', '\\'])
const isWordChar = (ch: string) => /[\p{L}\p{N}]/u.test(ch)

function findClosingBracket(raw: string, openIdx: number): number {
  let depth = 0
  for (let i = openIdx; i < raw.length; i++) {
    const c = raw[i]
    if (c === '\\') { i++; continue }
    if (c === '[') depth++
    else if (c === ']') { depth--; if (depth === 0) return i }
    else if (c === '\n') return -1
  }
  return -1
}

function indexOfIgnoreCase(haystack: string, needle: string, start: number): number {
  return haystack.toLowerCase().indexOf(needle.toLowerCase(), start)
}

function findClosingDelim(raw: string, delim: string, from: number, wordBoundaryAfter = false): number {
  let idx = raw.indexOf(delim, from)
  while (idx >= 0) {
    const beforeOk = idx > from && !/\s/.test(raw[idx - 1])
    const afterIdx = idx + delim.length
    const afterOk = !wordBoundaryAfter || afterIdx >= raw.length || !isWordChar(raw[afterIdx])
    if (beforeOk && afterOk) return idx
    idx = raw.indexOf(delim, idx + 1)
  }
  return -1
}

function findSingleClosingDelim(raw: string, ch: string, from: number, wordBoundaryAfter: boolean): number {
  for (let i = from; i < raw.length; i++) {
    if (raw[i] === '\\') { i++; continue }
    if (raw[i] === ch) {
      if (i + 1 < raw.length && raw[i + 1] === ch) { i++; continue }
      const beforeOk = i > from && !/\s/.test(raw[i - 1])
      const afterOk = !wordBoundaryAfter || i + 1 >= raw.length || !isWordChar(raw[i + 1])
      if (beforeOk && afterOk) return i
    }
  }
  return -1
}

export function parseInlineSpans(raw: string, inheritedMarks: InlineMark[] = [], inheritedLinkUrl: string | null = null): RichSpan[] {
  if (!raw) return []
  const out: RichSpan[] = []
  let buf = ''
  const flush = () => {
    if (buf) {
      out.push({ text: buf, marks: sortMarks(inheritedMarks), linkUrl: inheritedLinkUrl, noteLink: null })
      buf = ''
    }
  }

  let i = 0
  const n = raw.length
  while (i < n) {
    // 1. Escapes
    if (raw[i] === '\\' && i + 1 < n && ESCAPABLE.has(raw[i + 1])) {
      buf += raw[i + 1]
      i += 2
      continue
    }

    // 2. Inline code
    if (raw[i] === '`') {
      const ticks = raw[i + 1] === '`' ? 2 : 1
      const delim = ticks === 2 ? '``' : '`'
      const close = raw.indexOf(delim, i + ticks)
      if (close > i + ticks) {
        let inner = raw.slice(i + ticks, close)
        if (ticks === 2 && inner.startsWith(' ') && inner.endsWith(' ') && inner.length >= 2) inner = inner.slice(1, -1)
        if (inner) {
          flush()
          out.push({ text: inner, marks: sortMarks([...inheritedMarks, 'CODE']), linkUrl: inheritedLinkUrl, noteLink: null })
          i = close + ticks
          continue
        }
      }
    }

    // 3. Note link: [[Target]]
    if (raw.startsWith('[[', i)) {
      const close = raw.indexOf(']]', i + 2)
      if (close > i + 2) {
        const inner = raw.slice(i + 2, close)
        if (!inner.includes('[') && !inner.includes('\n') && inner.trim()) {
          flush()
          const target = inner.trim()
          out.push({ text: target, marks: sortMarks(inheritedMarks), linkUrl: null, noteLink: target })
          i = close + 2
          continue
        }
      }
    }

    // 4. Hyperlink: [label](url)
    if (raw[i] === '[' && !inheritedLinkUrl) {
      const closeBracket = findClosingBracket(raw, i)
      if (closeBracket > i + 1 && raw[closeBracket + 1] === '(') {
        const closeParen = raw.indexOf(')', closeBracket + 2)
        if (closeParen > closeBracket + 2) {
          const url = raw.slice(closeBracket + 2, closeParen).trim()
          if (isSafeLinkUrl(url)) {
            flush()
            out.push(...parseInlineSpans(raw.slice(i + 1, closeBracket), inheritedMarks, url))
            i = closeParen + 1
            continue
          }
        }
      }
    }

    // 5. Underline: <u>...</u>
    if (raw.slice(i, i + 3).toLowerCase() === '<u>') {
      const close = indexOfIgnoreCase(raw, '</u>', i + 3)
      if (close > i + 3) {
        flush()
        out.push(...parseInlineSpans(raw.slice(i + 3, close), [...inheritedMarks, 'UNDERLINE'], inheritedLinkUrl))
        i = close + 4
        continue
      }
    }

    // 6. Bold + Italic: ***...***
    if (raw.startsWith('***', i) && i + 3 < n && !/\s/.test(raw[i + 3])) {
      const close = findClosingDelim(raw, '***', i + 3)
      if (close > i + 3) {
        flush()
        out.push(...parseInlineSpans(raw.slice(i + 3, close), [...inheritedMarks, 'BOLD', 'ITALIC'], inheritedLinkUrl))
        i = close + 3
        continue
      }
    }

    // 7. Bold: **...** or __...__
    if ((raw.startsWith('**', i) || raw.startsWith('__', i)) && i + 2 < n && !/\s/.test(raw[i + 2])) {
      const delim = raw.slice(i, i + 2)
      const boundaryOk = delim === '**' || i === 0 || !isWordChar(raw[i - 1])
      if (boundaryOk) {
        const close = findClosingDelim(raw, delim, i + 2, delim === '__')
        if (close > i + 2) {
          flush()
          out.push(...parseInlineSpans(raw.slice(i + 2, close), [...inheritedMarks, 'BOLD'], inheritedLinkUrl))
          i = close + 2
          continue
        }
      }
    }

    // 8. Strikethrough: ~~...~~
    if (raw.startsWith('~~', i) && i + 2 < n && !/\s/.test(raw[i + 2])) {
      const close = findClosingDelim(raw, '~~', i + 2)
      if (close > i + 2) {
        flush()
        out.push(...parseInlineSpans(raw.slice(i + 2, close), [...inheritedMarks, 'STRIKE'], inheritedLinkUrl))
        i = close + 2
        continue
      }
    }

    // 9. Highlight: ==...==
    if (raw.startsWith('==', i) && i + 2 < n && !/\s/.test(raw[i + 2])) {
      const close = findClosingDelim(raw, '==', i + 2)
      if (close > i + 2) {
        flush()
        out.push(...parseInlineSpans(raw.slice(i + 2, close), [...inheritedMarks, 'HIGHLIGHT'], inheritedLinkUrl))
        i = close + 2
        continue
      }
    }

    // 10. Italic: *...* or _..._
    if ((raw[i] === '*' || raw[i] === '_') && i + 1 < n && !/\s/.test(raw[i + 1]) && raw[i + 1] !== raw[i]) {
      const ch = raw[i]
      const boundaryOk = ch === '*' || i === 0 || !isWordChar(raw[i - 1])
      if (boundaryOk) {
        const close = findSingleClosingDelim(raw, ch, i + 1, ch === '_')
        if (close > i + 1) {
          flush()
          out.push(...parseInlineSpans(raw.slice(i + 1, close), [...inheritedMarks, 'ITALIC'], inheritedLinkUrl))
          i = close + 1
          continue
        }
      }
    }

    buf += raw[i]
    i++
  }
  flush()
  return normalizeSpans(out)
}

export function serializeInlineSpans(spans: RichSpan[]): string {
  const norm = normalizeSpans(spans)
  if (!norm.length) return ''
  let out = ''
  for (const span of norm) {
    if (span.noteLink) {
      const target = span.text.trim() || span.noteLink
      out += `[[${target}]]`
      continue
    }
    const hasFormatting = span.marks.length > 0 || Boolean(span.linkUrl)
    if (!hasFormatting) {
      out += span.text
      continue
    }
    const m = /^(\s*)([\s\S]*?)(\s*)$/.exec(span.text)!
    const lead = m[1]
    let core = m[2]
    const trail = m[3]
    if (!core) {
      out += span.text
      continue
    }
    const marks = new Set(span.marks)
    if (marks.has('CODE')) core = core.includes('`') ? `\`\` ${core} \`\`` : `\`${core}\``
    if (marks.has('BOLD')) core = `**${core}**`
    if (marks.has('ITALIC')) core = `*${core}*`
    if (marks.has('STRIKE')) core = `~~${core}~~`
    if (marks.has('HIGHLIGHT')) core = `==${core}==`
    if (marks.has('UNDERLINE')) core = `<u>${core}</u>`
    if (span.linkUrl && isSafeLinkUrl(span.linkUrl)) core = `[${core}](${span.linkUrl.trim()})`
    out += lead + core + trail
  }
  return out
}

// ------------------------------------------------------------------ Block parser & serializer

const HEADING_RE = /^(#{1,6})\s+(.*?)\s*#*\s*$/
const DIVIDER_RE = /^\s*(?:-{3,}|\*{3,}|_{3,})\s*$/
const TASK_RE = /^(\s*)[-*+]\s+\[([ xX])]\s?(.*)$/
const BULLET_RE = /^(\s*)[-*+]\s+(.*)$/
const NUMBERED_RE = /^(\s*)\d+[.)]\s+(.*)$/
const QUOTE_RE = /^\s*>\s?(.*)$/

export function fromMarkdown(markdown: string): RichBlock[] {
  if (!markdown) return [makeBlock({ type: 'PARAGRAPH' })]
  const lines = markdown.replace(/\r\n/g, '\n').split('\n')
  const out: RichBlock[] = []
  let i = 0
  while (i < lines.length) {
    const line = lines[i]
    const trimmed = line.trim()

    // 1. Fenced code block
    if (trimmed.startsWith('```')) {
      const lang = trimmed.slice(3).trim()
      const codeLines: string[] = []
      i++
      while (i < lines.length && !lines[i].trim().startsWith('```')) codeLines.push(lines[i++])
      if (i < lines.length && lines[i].trim().startsWith('```')) i++
      const code = codeLines.join('\n')
      out.push(makeBlock({ type: 'CODE', language: lang, spans: code ? [{ text: code, marks: [] }] : [] }))
      continue
    }

    // 2. Markdown table
    if (isTableRow(line) && i + 1 < lines.length && isTableDivider(lines[i + 1])) {
      const rows = [splitRow(line)]
      i += 2
      while (i < lines.length && isTableRow(lines[i]) && !isTableDivider(lines[i])) rows.push(splitRow(lines[i++]))
      const width = Math.max(1, ...rows.map((r) => r.length))
      out.push(makeBlock({ type: 'TABLE', rows: rows.map((r) => [...r, ...Array(Math.max(0, width - r.length)).fill('')]) }))
      continue
    }

    // 3. Heading
    let m: RegExpExecArray | null
    if ((m = HEADING_RE.exec(trimmed))) {
      const lvl = Math.min(6, Math.max(1, m[1].length))
      out.push(makeBlock({ type: `H${lvl}` as BlockType, spans: parseInlineSpans(m[2]) }))
      i++
      continue
    }

    // 4. Divider
    if (DIVIDER_RE.test(trimmed)) {
      out.push(makeBlock({ type: 'DIVIDER' }))
      i++
      continue
    }

    // 5. Task item
    if ((m = TASK_RE.exec(line))) {
      const indent = Math.min(MAX_INDENT, Math.floor(m[1].length / 2))
      const done = m[2].toLowerCase() === 'x'
      out.push(makeBlock({ type: done ? 'TASK_DONE' : 'TASK_OPEN', indent, spans: parseInlineSpans(m[3]) }))
      i++
      continue
    }

    // 6. Bullet item
    if ((m = BULLET_RE.exec(line))) {
      const indent = Math.min(MAX_INDENT, Math.floor(m[1].length / 2))
      out.push(makeBlock({ type: 'BULLET', indent, spans: parseInlineSpans(m[2]) }))
      i++
      continue
    }

    // 7. Numbered item
    if ((m = NUMBERED_RE.exec(line))) {
      const indent = Math.min(MAX_INDENT, Math.floor(m[1].length / 2))
      out.push(makeBlock({ type: 'NUMBERED', indent, spans: parseInlineSpans(m[2]) }))
      i++
      continue
    }

    // 8. Blockquote
    if ((m = QUOTE_RE.exec(line))) {
      out.push(makeBlock({ type: 'QUOTE', spans: parseInlineSpans(m[1]) }))
      i++
      continue
    }

    // 9. Paragraph
    out.push(makeBlock({ type: 'PARAGRAPH', spans: parseInlineSpans(line) }))
    i++
  }
  return out.length ? out : [makeBlock({ type: 'PARAGRAPH' })]
}

export function toMarkdown(blocks: RichBlock[]): string {
  if (!blocks.length) return ''
  if (blocks.length === 1 && blocks[0].type === 'PARAGRAPH' && blocks[0].spans.length === 0) return ''
  const counters = Array(MAX_INDENT + 1).fill(0)
  const lines: string[] = []
  for (const b of blocks) {
    if (b.type === 'NUMBERED') {
      const lvl = Math.min(MAX_INDENT, Math.max(0, b.indent))
      counters[lvl] += 1
      for (let k = lvl + 1; k <= MAX_INDENT; k++) counters[k] = 0
      lines.push(`${'  '.repeat(lvl)}${counters[lvl]}. ${serializeInlineSpans(b.spans)}`)
      continue
    }
    counters.fill(0)
    const indent = '  '.repeat(Math.min(MAX_INDENT, Math.max(0, b.indent)))
    switch (b.type) {
      case 'PARAGRAPH': lines.push(serializeInlineSpans(b.spans)); break
      case 'H1': case 'H2': case 'H3': case 'H4': case 'H5': case 'H6':
        lines.push(`${'#'.repeat(headingLevel(b.type))} ${serializeInlineSpans(b.spans)}`); break
      case 'BULLET': lines.push(`${indent}- ${serializeInlineSpans(b.spans)}`); break
      case 'TASK_OPEN': lines.push(`${indent}- [ ] ${serializeInlineSpans(b.spans)}`); break
      case 'TASK_DONE': lines.push(`${indent}- [x] ${serializeInlineSpans(b.spans)}`); break
      case 'QUOTE': lines.push(`> ${serializeInlineSpans(b.spans)}`); break
      case 'CODE': {
        const lang = b.language.trim()
        const code = blockPlainText(b)
        lines.push(code ? `\`\`\`${lang}\n${code}\n\`\`\`` : `\`\`\`${lang}\n\`\`\``)
        break
      }
      case 'DIVIDER': lines.push('---'); break
      case 'TABLE': lines.push(tableToMarkdown(b.rows.length ? b.rows : blankTable(2, 2))); break
    }
  }
  return lines.join('\n')
}

export function displayNumberAt(blocks: RichBlock[], index: number): number {
  const target = blocks[index]
  if (!target || target.type !== 'NUMBERED') return 1
  let count = 0
  for (let i = index; i >= 0; i--) {
    const b = blocks[i]
    if (b.type !== 'NUMBERED' || b.indent < target.indent) break
    if (b.indent === target.indent) count++
  }
  return Math.max(1, count)
}

// ------------------------------------------------------------------ Character-level span editing

export function sliceSpans(spans: RichSpan[], start: number, end: number): RichSpan[] {
  if (start >= end || !spans.length) return []
  const out: RichSpan[] = []
  let pos = 0
  for (const s of spans) {
    const sEnd = pos + s.text.length
    const lo = Math.max(start, pos)
    const hi = Math.min(end, sEnd)
    if (lo < hi) out.push({ ...s, marks: [...s.marks], text: s.text.slice(lo - pos, hi - pos) })
    pos = sEnd
    if (pos >= end) break
  }
  return normalizeSpans(out)
}

export function spanAtCursor(spans: RichSpan[], offset: number): RichSpan | null {
  if (!spans.length) return null
  let pos = 0
  let lastBefore: RichSpan | null = null
  for (const s of spans) {
    const sEnd = pos + s.text.length
    if (offset > pos && offset <= sEnd) return s
    if (offset === pos) return lastBefore ?? s
    lastBefore = s
    pos = sEnd
  }
  return spans[spans.length - 1] ?? null
}

export function marksAt(spans: RichSpan[], start: number, end: number): InlineMark[] {
  const lo = Math.min(start, end)
  const hi = Math.max(start, end)
  if (lo === hi) return spanAtCursor(spans, lo)?.marks ?? []
  const selected = sliceSpans(spans, lo, hi)
  if (!selected.length) return []
  let acc = new Set<InlineMark>(selected[0].marks)
  for (let i = 1; i < selected.length; i++) {
    const cur = new Set(selected[i].marks)
    acc = new Set([...acc].filter((m) => cur.has(m)))
  }
  return sortMarks(acc)
}

export function toggleMark(spans: RichSpan[], start: number, end: number, mark: InlineMark): RichSpan[] {
  const total = spans.reduce((a, s) => a + s.text.length, 0)
  const lo = Math.max(0, Math.min(start, end, total))
  const hi = Math.max(lo, Math.min(Math.max(start, end), total))
  if (lo === hi) return spans
  const selected = sliceSpans(spans, lo, hi)
  const on = selected.length > 0 && selected.every((s) => s.marks.includes(mark))
  const updated = selected.map((s) => ({
    ...s,
    marks: on ? s.marks.filter((m) => m !== mark) : sortMarks([...s.marks, mark]),
  }))
  return normalizeSpans([...sliceSpans(spans, 0, lo), ...updated, ...sliceSpans(spans, hi, total)])
}

export function applyLink(spans: RichSpan[], start: number, end: number, url: string | null, label?: string): { spans: RichSpan[]; caret: number } {
  const total = spans.reduce((a, s) => a + s.text.length, 0)
  const lo = Math.max(0, Math.min(start, end, total))
  const hi = Math.max(lo, Math.min(Math.max(start, end), total))
  const cleanUrl = url && isSafeLinkUrl(url) ? url.trim() : null
  const before = sliceSpans(spans, 0, lo)
  const after = sliceSpans(spans, hi, total)
  if (lo === hi) {
    if (!cleanUrl) return { spans, caret: lo }
    const text = label?.trim() || cleanUrl
    return { spans: normalizeSpans([...before, { text, marks: [], linkUrl: cleanUrl, noteLink: null }, ...after]), caret: lo + text.length }
  }
  const mid: RichSpan[] = label?.trim()
    ? [{ text: label.trim(), marks: marksAt(spans, lo, hi), linkUrl: cleanUrl, noteLink: null }]
    : sliceSpans(spans, lo, hi).map((s) => ({ ...s, linkUrl: cleanUrl, noteLink: null }))
  const len = mid.reduce((a, s) => a + s.text.length, 0)
  return { spans: normalizeSpans([...before, ...mid, ...after]), caret: lo + len }
}

export function detectBlockShortcut(plain: string): { type: BlockType; rest: string } | null {
  if (plain.startsWith('###### ')) return { type: 'H6', rest: plain.slice(7) }
  if (plain.startsWith('##### ')) return { type: 'H5', rest: plain.slice(6) }
  if (plain.startsWith('#### ')) return { type: 'H4', rest: plain.slice(5) }
  if (plain.startsWith('### ')) return { type: 'H3', rest: plain.slice(4) }
  if (plain.startsWith('## ')) return { type: 'H2', rest: plain.slice(3) }
  if (plain.startsWith('# ')) return { type: 'H1', rest: plain.slice(2) }
  if (plain.startsWith('[] ')) return { type: 'TASK_OPEN', rest: plain.slice(3) }
  if (plain.startsWith('[ ] ')) return { type: 'TASK_OPEN', rest: plain.slice(4) }
  if (plain.startsWith('[x] ') || plain.startsWith('[X] ')) return { type: 'TASK_DONE', rest: plain.slice(4) }
  if (plain.startsWith('- [ ] ') || plain.startsWith('* [ ] ')) return { type: 'TASK_OPEN', rest: plain.slice(6) }
  if (plain.startsWith('- [x] ') || plain.startsWith('- [X] ')) return { type: 'TASK_DONE', rest: plain.slice(6) }
  if (plain.startsWith('- ') || plain.startsWith('* ')) return { type: 'BULLET', rest: plain.slice(2) }
  if (plain.startsWith('1. ')) return { type: 'NUMBERED', rest: plain.slice(3) }
  if (plain.startsWith('> ')) return { type: 'QUOTE', rest: plain.slice(2) }
  if (plain === '---') return { type: 'DIVIDER', rest: '' }
  return null
}

export function linkUrlAt(spans: RichSpan[], start: number, end: number): string | null {
  const lo = Math.min(start, end)
  const hi = Math.max(start, end)
  if (lo === hi) return spanAtCursor(spans, lo)?.linkUrl ?? null
  return sliceSpans(spans, lo, hi).find((s) => s.linkUrl)?.linkUrl ?? null
}

export function insertNoteLink(spans: RichSpan[], start: number, end: number, title: string): { spans: RichSpan[]; caret: number } {
  const clean = title.trim()
  if (!clean) return { spans, caret: start }
  const total = spans.reduce((a, s) => a + s.text.length, 0)
  const lo = Math.max(0, Math.min(start, end, total))
  const hi = Math.max(lo, Math.min(Math.max(start, end), total))
  const before = sliceSpans(spans, 0, lo)
  const after = sliceSpans(spans, hi, total)
  return {
    spans: normalizeSpans([...before, { text: clean, marks: [], linkUrl: null, noteLink: clean }, ...after]),
    caret: lo + clean.length,
  }
}

export function clearFormatting(spans: RichSpan[], start: number, end: number): RichSpan[] {
  const total = spans.reduce((a, s) => a + s.text.length, 0)
  const lo = Math.max(0, Math.min(start, end, total))
  const hi = Math.max(lo, Math.min(Math.max(start, end), total))
  if (lo === hi) return normalizeSpans(spans.map((s) => ({ text: s.text, marks: [], linkUrl: null, noteLink: null })))
  return normalizeSpans([
    ...sliceSpans(spans, 0, lo),
    ...sliceSpans(spans, lo, hi).map((s) => ({ text: s.text, marks: [], linkUrl: null, noteLink: null })),
    ...sliceSpans(spans, hi, total),
  ])
}

export function applyPlainTextDiff(
  spans: RichSpan[],
  oldPlain: string,
  newPlain: string,
  activeMarks: InlineMark[] | null = null,
): RichSpan[] {
  if (oldPlain === newPlain) return spans
  if (!newPlain) return []
  const minLen = Math.min(oldPlain.length, newPlain.length)
  let prefix = 0
  while (prefix < minLen && oldPlain[prefix] === newPlain[prefix]) prefix++
  let suffix = 0
  while (suffix < minLen - prefix && oldPlain[oldPlain.length - 1 - suffix] === newPlain[newPlain.length - 1 - suffix]) suffix++
  const removeStart = prefix
  const removeEnd = oldPlain.length - suffix
  const inserted = newPlain.slice(prefix, newPlain.length - suffix)
  const before = sliceSpans(spans, 0, removeStart)
  const after = sliceSpans(spans, removeEnd, oldPlain.length)
  const inherited = spanAtCursor(spans, removeStart)
  const insertMarks = activeMarks ?? inherited?.marks ?? []
  const mid: RichSpan[] = !inserted
    ? []
    : inherited?.noteLink && removeStart > 0 && removeStart < oldPlain.length
      ? [{ text: inserted, marks: insertMarks, linkUrl: null, noteLink: inherited.noteLink }]
      : [{ text: inserted, marks: insertMarks, linkUrl: inherited?.linkUrl ?? null, noteLink: null }]
  return normalizeSpans([...before, ...mid, ...after].map((s) => (s.noteLink ? { ...s, noteLink: s.text.trim() || null } : s)))
}

export function splitBlock(block: RichBlock, cursor: number): RichBlock[] {
  const plainLen = blockPlainText(block).length
  const at = Math.max(0, Math.min(cursor, plainLen))
  if (plainLen === 0 && (isListLike(block.type) || block.type === 'QUOTE' || isHeading(block.type))) {
    return [{ ...block, type: 'PARAGRAPH', indent: 0 }]
  }
  const firstSpans = sliceSpans(block.spans, 0, at)
  const secondSpans = sliceSpans(block.spans, at, plainLen)
  const nextType: BlockType = block.type === 'BULLET'
    ? 'BULLET'
    : block.type === 'NUMBERED'
      ? 'NUMBERED'
      : isTask(block.type)
        ? 'TASK_OPEN'
        : 'PARAGRAPH'
  return [
    { ...block, spans: firstSpans },
    makeBlock({ type: nextType, spans: secondSpans, indent: isListLike(nextType) ? block.indent : 0 }),
  ]
}

export function mergeBlocks(prev: RichBlock, next: RichBlock): { block: RichBlock; caret: number } {
  const caret = blockPlainText(prev).length
  return { block: { ...prev, spans: normalizeSpans([...prev.spans, ...next.spans]) }, caret }
}

export function toggleBlockType(block: RichBlock, target: BlockType): RichBlock {
  if (target === 'DIVIDER') return { ...block, type: 'DIVIDER', spans: [], indent: 0 }
  if (block.type === target) return { ...block, type: 'PARAGRAPH', indent: 0 }
  return { ...block, type: target, indent: isListLike(target) ? Math.min(MAX_INDENT, Math.max(0, block.indent)) : 0 }
}

// ------------------------------------------------------------------ HTML <-> RichBlocks (for web WYSIWYG & rich paste)

const escHtml = (s: string) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')

export function spansToHtml(spans: RichSpan[]): string {
  const norm = normalizeSpans(spans)
  if (!norm.length) return ''
  return norm.map((s) => {
    if (s.noteLink) {
      return `<span class="rich-note-link" data-note-link="${escHtml(s.noteLink)}">${escHtml(s.text)}</span>`
    }
    let html = escHtml(s.text)
    const marks = new Set(s.marks)
    if (marks.has('CODE')) html = `<code>${html}</code>`
    if (marks.has('BOLD')) html = `<strong>${html}</strong>`
    if (marks.has('ITALIC')) html = `<em>${html}</em>`
    if (marks.has('UNDERLINE')) html = `<u>${html}</u>`
    if (marks.has('STRIKE')) html = `<del>${html}</del>`
    if (marks.has('HIGHLIGHT')) html = `<mark>${html}</mark>`
    if (s.linkUrl && isSafeLinkUrl(s.linkUrl)) {
      html = `<a href="${escHtml(s.linkUrl)}" target="_blank" rel="noopener noreferrer">${html}</a>`
    }
    return html
  }).join('')
}

/** Extracts inline RichSpans cleanly from an arbitrary DOM subtree (contentEditable or pasted HTML). */
export function domInlineToSpans(
  node: Node,
  inheritedMarks: InlineMark[] = [],
  inheritedLink: string | null = null,
): RichSpan[] {
  if (node.nodeType === 3) { // TEXT_NODE
    const text = (node.textContent ?? '').replace(/\u00a0/g, ' ').replace(/\u200b/g, '')
    return text ? [{ text, marks: sortMarks(inheritedMarks), linkUrl: inheritedLink, noteLink: null }] : []
  }
  if (node.nodeType !== 1) return []
  const el = node as HTMLElement
  const tag = el.tagName.toLowerCase()
  if (tag === 'br') return []
  if (tag === 'script' || tag === 'style') return []

  const noteLink = el.getAttribute('data-note-link')
  if (noteLink) {
    const t = (el.textContent ?? '').replace(/\u200b/g, '').trim()
    return t ? [{ text: t, marks: sortMarks(inheritedMarks), linkUrl: null, noteLink: t }] : []
  }

  const nextMarks = [...inheritedMarks]
  let nextLink = inheritedLink
  if (tag === 'strong' || tag === 'b') nextMarks.push('BOLD')
  if (tag === 'em' || tag === 'i') nextMarks.push('ITALIC')
  if (tag === 'u') nextMarks.push('UNDERLINE')
  if (tag === 'del' || tag === 's' || tag === 'strike') nextMarks.push('STRIKE')
  if (tag === 'mark') nextMarks.push('HIGHLIGHT')
  if (tag === 'code') nextMarks.push('CODE')
  if (tag === 'a') {
    const href = el.getAttribute('href') ?? ''
    if (isSafeLinkUrl(href)) nextLink = href.trim()
  }
  // Handle inline CSS styles produced by Chrome/Docs/Word rich paste or execCommand
  const style = el.style
  if (style) {
    const fw = style.fontWeight
    if (fw === 'bold' || (Number(fw) >= 600)) nextMarks.push('BOLD')
    if (style.fontStyle === 'italic') nextMarks.push('ITALIC')
    const td = style.textDecoration || style.textDecorationLine || ''
    if (td.includes('underline')) nextMarks.push('UNDERLINE')
    if (td.includes('line-through')) nextMarks.push('STRIKE')
    if (style.backgroundColor && !['transparent', 'rgba(0, 0, 0, 0)', 'inherit', 'initial'].includes(style.backgroundColor.toLowerCase()) && tag === 'span') {
      nextMarks.push('HIGHLIGHT')
    }
  }

  const out: RichSpan[] = []
  for (const child of Array.from(el.childNodes)) {
    out.push(...domInlineToSpans(child, nextMarks, nextLink))
  }
  return normalizeSpans(out)
}

/** Converts pasted rich HTML (from websites, Google Docs, Gmail, Word) into clean RichBlocks. */
export function htmlToBlocks(html: string): RichBlock[] {
  if (!html.trim()) return []
  const parser = new DOMParser()
  const doc = parser.parseFromString(html, 'text/html')
  const blocks: RichBlock[] = []

  const walk = (parent: Node, listIndent = 0) => {
    for (const child of Array.from(parent.childNodes)) {
      if (child.nodeType === 3) {
        const txt = (child.textContent ?? '').replace(/\u00a0/g, ' ').trim()
        if (txt) blocks.push(makeBlock({ type: 'PARAGRAPH', spans: [{ text: txt, marks: [] }] }))
        continue
      }
      if (child.nodeType !== 1) continue
      const el = child as HTMLElement
      const tag = el.tagName.toLowerCase()
      if (tag === 'script' || tag === 'style' || tag === 'meta' || tag === 'link') continue

      if (/^h[1-6]$/.test(tag)) {
        blocks.push(makeBlock({ type: tag.toUpperCase() as BlockType, spans: domInlineToSpans(el) }))
      } else if (tag === 'hr') {
        blocks.push(makeBlock({ type: 'DIVIDER' }))
      } else if (tag === 'pre') {
        const codeEl = el.querySelector('code')
        const langMatch = codeEl?.className.match(/language-([a-z0-9_+-]+)/i)
        const code = (codeEl?.textContent ?? el.textContent ?? '').replace(/\r\n/g, '\n').replace(/\n$/, '')
        blocks.push(makeBlock({ type: 'CODE', language: langMatch?.[1] ?? '', spans: code ? [{ text: code, marks: [] }] : [] }))
      } else if (tag === 'blockquote') {
        const innerLines = (el.textContent ?? '').trim()
        if (el.querySelector('p, div, li')) {
          const inner: RichBlock[] = []
          const prevLen = blocks.length
          walk(el, listIndent)
          for (let k = prevLen; k < blocks.length; k++) {
            inner.push({ ...blocks[k], type: 'QUOTE' })
          }
          blocks.splice(prevLen, blocks.length - prevLen, ...inner)
        } else if (innerLines) {
          blocks.push(makeBlock({ type: 'QUOTE', spans: domInlineToSpans(el) }))
        }
      } else if (tag === 'ul' || tag === 'ol') {
        const ordered = tag === 'ol'
        for (const li of Array.from(el.children)) {
          if (li.tagName.toLowerCase() !== 'li') continue
          const cb = li.querySelector(':scope > input[type="checkbox"]') as HTMLInputElement | null
          const nestedLists = Array.from(li.children).filter((c) => c.tagName.toLowerCase() === 'ul' || c.tagName.toLowerCase() === 'ol')
          const clone = li.cloneNode(true) as HTMLElement
          clone.querySelectorAll(':scope > ul, :scope > ol, :scope > input[type="checkbox"]').forEach((x) => x.remove())
          const spans = domInlineToSpans(clone)
          const type: BlockType = cb ? (cb.checked ? 'TASK_DONE' : 'TASK_OPEN') : ordered ? 'NUMBERED' : 'BULLET'
          blocks.push(makeBlock({ type, indent: Math.min(MAX_INDENT, listIndent), spans }))
          for (const nested of nestedLists) walk(nested, listIndent + 1)
        }
      } else if (tag === 'table') {
        const trs = Array.from(el.querySelectorAll('tr'))
        const rows = trs.map((tr) => Array.from(tr.querySelectorAll('th, td')).map((td) => serializeInlineSpans(domInlineToSpans(td)).replace(/\n/g, ' ').trim()))
          .filter((r) => r.length > 0)
        if (rows.length) {
          const width = Math.max(...rows.map((r) => r.length))
          const norm = rows.map((r) => [...r, ...Array(width - r.length).fill('')])
          if (norm.length === 1) norm.push(Array(width).fill(''))
          blocks.push(makeBlock({ type: 'TABLE', rows: norm }))
        }
      } else if (tag === 'p' || tag === 'div' || tag === 'section' || tag === 'article' || tag === 'main') {
        const hasBlockChild = Array.from(el.children).some((c) =>
          /^(p|div|h[1-6]|ul|ol|blockquote|pre|table|hr|section|article)$/i.test(c.tagName),
        )
        if (hasBlockChild) {
          walk(el, listIndent)
        } else {
          // Split by <br> into separate lines cleanly
          const segments: Node[][] = [[]]
          for (const c of Array.from(el.childNodes)) {
            if (c.nodeType === 1 && (c as HTMLElement).tagName.toLowerCase() === 'br') segments.push([])
            else segments[segments.length - 1].push(c)
          }
          for (const seg of segments) {
            const spans: RichSpan[] = []
            for (const n of seg) spans.push(...domInlineToSpans(n))
            blocks.push(makeBlock({ type: 'PARAGRAPH', spans: normalizeSpans(spans) }))
          }
        }
      } else {
        const spans = domInlineToSpans(el)
        if (spans.length) blocks.push(makeBlock({ type: 'PARAGRAPH', spans }))
      }
    }
  }

  walk(doc.body, 0)
  return blocks
}

/** Convenience helper: converts pasted rich HTML directly to clean Markdown. */
export function htmlToMarkdown(html: string): string {
  const blocks = htmlToBlocks(html)
  return blocks.length ? toMarkdown(blocks) : ''
}
