// Shared everyday productivity tools, mirrored 1:1 in app/.../domain/ProductivityTools.kt:
//  1. OpenTasks   — cross-note interactive inbox of all unticked checklist & Markdown tasks.
//  2. QuickMath   — safe offline inline calculator, percentages & unit conversions.
//  3. RichCopy    — clean HTML + plain-text export for pasting formatted notes into Gmail/Docs/Slack.
//  4. FocusTimer  — countdown formatting and focus session logging.
//  5. TextCleanup — deterministic line sort, deduplicate, blank-line cleanup, list style & case tools.
import { isPrivate, sortedChecklist, type ChecklistItem, type Note } from '../model'

// =========================================================================
// 1. All Open Tasks Inbox
// =========================================================================

export type TaskKind = 'CHECKLIST' | 'MARKDOWN'

export interface OpenTask {
  key: string
  noteId: string
  noteTitle: string
  noteColorKey: string
  tagIds: string[]
  kind: TaskKind
  itemId?: string
  lineIndex?: number
  text: string
  updatedAt: number
  isPinned: boolean
  dueMillis: number | null
}

export interface TaskNoteGroup {
  noteId: string
  noteTitle: string
  noteColorKey: string
  isPinned: boolean
  dueMillis: number | null
  tasks: OpenTask[]
}

const UNCHECKED_MD_TASK = /^(\s*[-*+]\s+)\[ \]\s+(.+)$/
const UNCHECKED_MD_PREFIX = /^(\s*[-*+]\s+)\[ \]/

/**
 * Collects every unticked checklist item and Markdown `- [ ]` task across active,
 * non-trashed, non-archived, non-private notes. Locked and password-protected notes
 * are always excluded.
 */
export function extractOpenTasks(notes: Note[]): OpenTask[] {
  const eligible = notes
    .filter((n) => !n.isTrashed && !n.isArchived && !isPrivate(n))
    .sort((a, b) =>
      Number(b.isPinned) - Number(a.isPinned) ||
      (a.reminderTimeMillis ?? Number.MAX_SAFE_INTEGER) - (b.reminderTimeMillis ?? Number.MAX_SAFE_INTEGER) ||
      b.updatedAt - a.updatedAt ||
      a.id.localeCompare(b.id),
    )

  const out: OpenTask[] = []
  for (const n of eligible) {
    const title = n.title.trim() || 'Untitled'
    if (n.noteType === 'CHECKLIST' || n.checklist.length > 0) {
      for (const item of sortedChecklist(n)) {
        const t = item.text.trim()
        if (!item.isChecked && t) {
          out.push({
            key: `cl:${n.id}:${item.id}`,
            noteId: n.id,
            noteTitle: title,
            noteColorKey: n.colorKey,
            tagIds: n.tagIds,
            kind: 'CHECKLIST',
            itemId: item.id,
            text: t,
            updatedAt: n.updatedAt,
            isPinned: n.isPinned,
            dueMillis: n.reminderTimeMillis,
          })
        }
      }
    }
    if (n.body.trim()) {
      const lines = n.body.split('\n')
      lines.forEach((line, idx) => {
        const m = UNCHECKED_MD_TASK.exec(line)
        if (m) {
          const t = m[2].trim()
          if (t) {
            out.push({
              key: `md:${n.id}:${idx}`,
              noteId: n.id,
              noteTitle: title,
              noteColorKey: n.colorKey,
              tagIds: n.tagIds,
              kind: 'MARKDOWN',
              lineIndex: idx,
              text: t,
              updatedAt: n.updatedAt,
              isPinned: n.isPinned,
              dueMillis: n.reminderTimeMillis,
            })
          }
        }
      })
    }
  }
  return out
}

export function filterOpenTasks(tasks: OpenTask[], query: string, tagIdsScope?: Set<string> | null): OpenTask[] {
  const words = query.trim().toLowerCase().split(/\s+/).filter(Boolean)
  return tasks.filter((task) => {
    if (tagIdsScope && !task.tagIds.some((t) => tagIdsScope.has(t))) return false
    if (!words.length) return true
    const hay = `${task.text} ${task.noteTitle}`.toLowerCase()
    return words.every((w) => hay.includes(w))
  })
}

export function groupTasksByNote(tasks: OpenTask[]): TaskNoteGroup[] {
  const map = new Map<string, OpenTask[]>()
  for (const t of tasks) {
    const arr = map.get(t.noteId) ?? []
    arr.push(t)
    map.set(t.noteId, arr)
  }
  return [...map.values()].map((list) => ({
    noteId: list[0].noteId,
    noteTitle: list[0].noteTitle,
    noteColorKey: list[0].noteColorKey,
    isPinned: list[0].isPinned,
    dueMillis: list[0].dueMillis,
    tasks: list,
  }))
}

/** Marks the unticked Markdown task at [lineIndex] as ticked (`[x]`), preserving indentation and bullet. */
export function tickMarkdownTaskLine(body: string, lineIndex: number): string {
  const lines = body.split('\n')
  if (lineIndex < 0 || lineIndex >= lines.length) return body
  if (!UNCHECKED_MD_TASK.test(lines[lineIndex])) return body
  lines[lineIndex] = lines[lineIndex].replace(UNCHECKED_MD_PREFIX, '$1[x]')
  return lines.join('\n')
}

// =========================================================================
// 2. Inline Quick Calculator & Unit Converter
// =========================================================================

export interface MathResult {
  lineIndex: number
  expression: string
  formattedValue: string
  numericValue: number
  unit?: string
}

const LEADING_BULLET_OR_LABEL = /^(?:\s*(?:[-*+]\s+(?:\[[ xX]]\s+)?|\d+[.)]\s+))?(?:[^:=+\-*/×÷^()%]{1,40}:\s+)?(.+)$/
const ALREADY_SOLVED = /=\s*[$€£₹]?\s*-?\d[\d,]*(?:\.\d+)?(?:\s*[°a-zA-Z]+(?:\s+oz)?)?\s*$/
const DATE_OR_PHONE = /^(?:\d{4}-\d{1,2}-\d{1,2}|\d{1,2}[/-]\d{1,2}[/-]\d{2,4}|\+?\d{1,3}[- ]\d{3}[- ]\d{3,4}(?:[- ]\d{4})?|\d{3}-\d{4})$/
const PCT_OF = /^([+-]?\d[\d,]*(?:\.\d+)?)\s*%\s+of\s+([$€£₹])?\s*([+-]?\d[\d,]*(?:\.\d+)?)$/i
const ADD_SUB_PCT = /^([$€£₹])?\s*([+-]?\d[\d,]*(?:\.\d+)?)\s*([+-])\s*(\d[\d,]*(?:\.\d+)?)\s*%$/
const UNIT_CONV = /^([+-]?\d[\d,]*(?:\.\d+)?)\s*(fl\s+oz|[°a-zA-Z]+)\s+(?:to|in|->)\s+(fl\s+oz|[°a-zA-Z]+)$/i
const HAS_OP = /[+\-*/×÷^]/

type Dim = 'length' | 'mass' | 'volume' | 'time' | 'data'
interface UnitDef { dim: Dim; toBase: number; label: string }

const UNITS: Record<string, UnitDef> = {
  mm: { dim: 'length', toBase: 0.001, label: 'mm' },
  cm: { dim: 'length', toBase: 0.01, label: 'cm' },
  m: { dim: 'length', toBase: 1, label: 'm' },
  meter: { dim: 'length', toBase: 1, label: 'm' },
  meters: { dim: 'length', toBase: 1, label: 'm' },
  metre: { dim: 'length', toBase: 1, label: 'm' },
  metres: { dim: 'length', toBase: 1, label: 'm' },
  km: { dim: 'length', toBase: 1000, label: 'km' },
  in: { dim: 'length', toBase: 0.0254, label: 'in' },
  inch: { dim: 'length', toBase: 0.0254, label: 'in' },
  inches: { dim: 'length', toBase: 0.0254, label: 'in' },
  ft: { dim: 'length', toBase: 0.3048, label: 'ft' },
  foot: { dim: 'length', toBase: 0.3048, label: 'ft' },
  feet: { dim: 'length', toBase: 0.3048, label: 'ft' },
  yd: { dim: 'length', toBase: 0.9144, label: 'yd' },
  yard: { dim: 'length', toBase: 0.9144, label: 'yd' },
  yards: { dim: 'length', toBase: 0.9144, label: 'yd' },
  mi: { dim: 'length', toBase: 1609.344, label: 'mi' },
  mile: { dim: 'length', toBase: 1609.344, label: 'mi' },
  miles: { dim: 'length', toBase: 1609.344, label: 'mi' },
  mg: { dim: 'mass', toBase: 0.001, label: 'mg' },
  g: { dim: 'mass', toBase: 1, label: 'g' },
  gm: { dim: 'mass', toBase: 1, label: 'g' },
  gram: { dim: 'mass', toBase: 1, label: 'g' },
  grams: { dim: 'mass', toBase: 1, label: 'g' },
  kg: { dim: 'mass', toBase: 1000, label: 'kg' },
  kilogram: { dim: 'mass', toBase: 1000, label: 'kg' },
  kilograms: { dim: 'mass', toBase: 1000, label: 'kg' },
  oz: { dim: 'mass', toBase: 28.349523125, label: 'oz' },
  ounce: { dim: 'mass', toBase: 28.349523125, label: 'oz' },
  ounces: { dim: 'mass', toBase: 28.349523125, label: 'oz' },
  lb: { dim: 'mass', toBase: 453.59237, label: 'lb' },
  lbs: { dim: 'mass', toBase: 453.59237, label: 'lb' },
  pound: { dim: 'mass', toBase: 453.59237, label: 'lb' },
  pounds: { dim: 'mass', toBase: 453.59237, label: 'lb' },
  ml: { dim: 'volume', toBase: 1, label: 'ml' },
  l: { dim: 'volume', toBase: 1000, label: 'L' },
  liter: { dim: 'volume', toBase: 1000, label: 'L' },
  liters: { dim: 'volume', toBase: 1000, label: 'L' },
  litre: { dim: 'volume', toBase: 1000, label: 'L' },
  litres: { dim: 'volume', toBase: 1000, label: 'L' },
  tsp: { dim: 'volume', toBase: 4.92892159375, label: 'tsp' },
  tbsp: { dim: 'volume', toBase: 14.78676478125, label: 'tbsp' },
  'fl oz': { dim: 'volume', toBase: 29.5735295625, label: 'fl oz' },
  cup: { dim: 'volume', toBase: 236.5882365, label: 'cups' },
  cups: { dim: 'volume', toBase: 236.5882365, label: 'cups' },
  pt: { dim: 'volume', toBase: 473.176473, label: 'pt' },
  pint: { dim: 'volume', toBase: 473.176473, label: 'pt' },
  pints: { dim: 'volume', toBase: 473.176473, label: 'pt' },
  gal: { dim: 'volume', toBase: 3785.411784, label: 'gal' },
  gallon: { dim: 'volume', toBase: 3785.411784, label: 'gal' },
  gallons: { dim: 'volume', toBase: 3785.411784, label: 'gal' },
  s: { dim: 'time', toBase: 1, label: 's' },
  sec: { dim: 'time', toBase: 1, label: 's' },
  secs: { dim: 'time', toBase: 1, label: 's' },
  second: { dim: 'time', toBase: 1, label: 's' },
  seconds: { dim: 'time', toBase: 1, label: 's' },
  min: { dim: 'time', toBase: 60, label: 'min' },
  mins: { dim: 'time', toBase: 60, label: 'min' },
  minute: { dim: 'time', toBase: 60, label: 'min' },
  minutes: { dim: 'time', toBase: 60, label: 'min' },
  h: { dim: 'time', toBase: 3600, label: 'hr' },
  hr: { dim: 'time', toBase: 3600, label: 'hr' },
  hrs: { dim: 'time', toBase: 3600, label: 'hr' },
  hour: { dim: 'time', toBase: 3600, label: 'hr' },
  hours: { dim: 'time', toBase: 3600, label: 'hr' },
  d: { dim: 'time', toBase: 86400, label: 'days' },
  day: { dim: 'time', toBase: 86400, label: 'days' },
  days: { dim: 'time', toBase: 86400, label: 'days' },
  wk: { dim: 'time', toBase: 604800, label: 'wk' },
  week: { dim: 'time', toBase: 604800, label: 'wk' },
  weeks: { dim: 'time', toBase: 604800, label: 'wk' },
  b: { dim: 'data', toBase: 1, label: 'B' },
  byte: { dim: 'data', toBase: 1, label: 'B' },
  bytes: { dim: 'data', toBase: 1, label: 'B' },
  kb: { dim: 'data', toBase: 1024, label: 'KB' },
  mb: { dim: 'data', toBase: 1024 ** 2, label: 'MB' },
  gb: { dim: 'data', toBase: 1024 ** 3, label: 'GB' },
  tb: { dim: 'data', toBase: 1024 ** 4, label: 'TB' },
}

function tempUnit(raw: string): string | null {
  const k = raw.toLowerCase().replace(/°/g, '')
  if (k === 'c' || k === 'celsius') return '°C'
  if (k === 'f' || k === 'fahrenheit') return '°F'
  if (k === 'k' || k === 'kelvin') return 'K'
  return null
}

function convertTemp(v: number, from: string, to: string): number {
  const c = from === '°C' ? v : from === '°F' ? ((v - 32) * 5) / 9 : v - 273.15
  return to === '°C' ? c : to === '°F' ? (c * 9) / 5 + 32 : c + 273.15
}

function parseNum(s: string): number | null {
  const n = Number(s.replace(/,/g, ''))
  return Number.isFinite(n) ? n : null
}

export function formatNumber(value: number): string {
  if (!Number.isFinite(value)) return ''
  const rounded = Math.round(value * 10_000) / 10_000
  const clean = Math.abs(rounded) < 1e-9 ? 0 : rounded
  return String(clean)
}

function parseExprSafe(input: string): number | null {
  let pos = 0
  let depth = 0
  const skipWs = () => { while (pos < input.length && /\s/.test(input[pos])) pos++ }

  const parseExpr = (): number | null => {
    let left = parseTerm()
    if (left == null) return null
    while (true) {
      skipWs()
      if (pos >= input.length) break
      const op = input[pos]
      if (op !== '+' && op !== '-') break
      pos++
      const right = parseTerm()
      if (right == null) return null
      left = op === '+' ? left + right : left - right
    }
    return left
  }

  const parseTerm = (): number | null => {
    let left = parsePower()
    if (left == null) return null
    while (true) {
      skipWs()
      if (pos >= input.length) break
      const op = input[pos]
      if (op !== '*' && op !== '/' && op !== '×' && op !== '÷') break
      pos++
      const right = parsePower()
      if (right == null) return null
      if (op === '*' || op === '×') left *= right
      else if (Math.abs(right) < 1e-15) return null
      else left /= right
    }
    return left
  }

  const parsePower = (): number | null => {
    const base = parseUnary()
    if (base == null) return null
    skipWs()
    if (pos < input.length && input[pos] === '^') {
      pos++
      const exp = parseUnary()
      if (exp == null || Math.abs(exp) > 100) return null
      return Math.pow(base, exp)
    }
    return base
  }

  const parseUnary = (): number | null => {
    skipWs()
    if (pos < input.length && (input[pos] === '+' || input[pos] === '-')) {
      const neg = input[pos] === '-'
      pos++
      const inner = parseUnary()
      return inner == null ? null : neg ? -inner : inner
    }
    return parseAtom()
  }

  const parseAtom = (): number | null => {
    skipWs()
    if (pos >= input.length) return null
    if (input[pos] === '(') {
      if (++depth > 32) return null
      pos++
      const v = parseExpr()
      skipWs()
      if (v == null || pos >= input.length || input[pos] !== ')') return null
      pos++
      depth--
      return v
    }
    const start = pos
    let sawDot = false
    while (pos < input.length && (/\d/.test(input[pos]) || (input[pos] === '.' && !sawDot))) {
      if (input[pos] === '.') sawDot = true
      pos++
    }
    if (pos === start) return null
    let v = Number(input.slice(start, pos))
    if (!Number.isFinite(v)) return null
    skipWs()
    if (pos < input.length && input[pos] === '%') {
      pos++
      v /= 100
    }
    return v
  }

  const v = parseExpr()
  skipWs()
  return v != null && pos === input.length && Number.isFinite(v) ? v : null
}

/** Evaluates one line of note text if it contains an unsolved calculation or unit conversion. */
export function evaluateLine(rawLine: string, lineIndex = 0): MathResult | null {
  const trimmed = rawLine.trim()
  if (!trimmed || ALREADY_SOLVED.test(trimmed)) return null
  const extracted = LEADING_BULLET_OR_LABEL.exec(trimmed)?.[1]?.trim() ?? trimmed
  const expr = extracted.replace(/=\s*$/, '').trim()
  if (!expr || DATE_OR_PHONE.test(expr)) return null

  const pctOf = PCT_OF.exec(expr)
  if (pctOf) {
    const p = parseNum(pctOf[1])
    const cur = pctOf[2] ?? ''
    const base = parseNum(pctOf[3])
    if (p == null || base == null) return null
    const v = (p / 100) * base
    return Number.isFinite(v) ? { lineIndex, expression: expr, formattedValue: `${cur}${formatNumber(v)}`, numericValue: v } : null
  }

  const addPct = ADD_SUB_PCT.exec(expr)
  if (addPct) {
    const cur = addPct[1] ?? ''
    const base = parseNum(addPct[2])
    const sign = addPct[3] === '-' ? -1 : 1
    const p = parseNum(addPct[4])
    if (base == null || p == null) return null
    const v = base + sign * base * (p / 100)
    return Number.isFinite(v) ? { lineIndex, expression: expr, formattedValue: `${cur}${formatNumber(v)}`, numericValue: v } : null
  }

  const conv = UNIT_CONV.exec(expr)
  if (conv) {
    const n = parseNum(conv[1])
    if (n == null) return null
    const fromRaw = conv[2].trim().toLowerCase().replace(/\s+/g, ' ')
    const toRaw = conv[3].trim().toLowerCase().replace(/\s+/g, ' ')
    const fromT = tempUnit(fromRaw)
    const toT = tempUnit(toRaw)
    if (fromT && toT) {
      const v = convertTemp(n, fromT, toT)
      return { lineIndex, expression: expr, formattedValue: `${formatNumber(v)} ${toT}`, numericValue: v, unit: toT }
    }
    const uFrom = UNITS[fromRaw]
    const uTo = UNITS[toRaw]
    if (uFrom && uTo && uFrom.dim === uTo.dim) {
      const v = (n * uFrom.toBase) / uTo.toBase
      return Number.isFinite(v) ? { lineIndex, expression: expr, formattedValue: `${formatNumber(v)} ${uTo.label}`, numericValue: v, unit: uTo.label } : null
    }
    return null
  }

  const currencies = new Set(expr.match(/[$€£₹]/g) ?? [])
  const cur = currencies.size === 1 ? [...currencies][0] : ''
  const cleaned = expr.replace(/[$€£₹,]/g, '')
  if (!HAS_OP.test(cleaned)) return null
  if (/^[+-]?\s*\d+(?:\.\d+)?$/.test(cleaned.trim())) return null
  const value = parseExprSafe(cleaned)
  if (value == null) return null
  return { lineIndex, expression: expr, formattedValue: `${cur}${formatNumber(value)}`, numericValue: value }
}

/** Returns every unsolved calculation/conversion detected in [text], in line order. */
export function detectInText(text: string): MathResult[] {
  const out: MathResult[] = []
  text.split('\n').forEach((line, idx) => {
    const r = evaluateLine(line, idx)
    if (r) out.push(r)
  })
  return out
}

/** Inserts `= <result>` onto the matching line in [text]. */
export function applyMathResult(text: string, result: MathResult): string {
  const lines = text.split('\n')
  if (result.lineIndex < 0 || result.lineIndex >= lines.length) return text
  const cur = lines[result.lineIndex].trimEnd()
  lines[result.lineIndex] = cur.endsWith('=') ? `${cur} ${result.formattedValue}` : `${cur} = ${result.formattedValue}`
  return lines.join('\n')
}

// =========================================================================
// 3. Copy Formatted (Rich HTML + Plain Text)
// =========================================================================

function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

function isSafeUrl(url: string): boolean {
  const u = url.trim().toLowerCase()
  return u.startsWith('http://') || u.startsWith('https://') || u.startsWith('mailto:')
}

function inlineMarkdownToHtml(raw: string): string {
  let out = escapeHtml(raw)
  const codeSpans: string[] = []
  out = out.replace(/`([^`]+)`/g, (_, inner: string) => {
    codeSpans.push(`<code>${inner}</code>`)
    return `\u0000CODE${codeSpans.length - 1}\u0000`
  })
  out = out.replace(/\[([^\]]+)]\(([^)]+)\)/g, (_, label: string, urlRaw: string) => {
    const url = urlRaw.replace(/&amp;/g, '&')
    return isSafeUrl(url) ? `<a href="${escapeHtml(url)}">${label}</a>` : label
  })
  out = out.replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
  out = out.replace(/~~(.+?)~~/g, '<s>$1</s>')
  out = out.replace(/(?<!\*)\*([^*]+)\*(?!\*)/g, '<em>$1</em>')
  codeSpans.forEach((html, i) => { out = out.replace(`\u0000CODE${i}\u0000`, html) })
  return out
}

/** Renders a note as clean semantic HTML suitable for pasting into Gmail, Google Docs, Word or Slack. */
export function noteToRichHtml(
  title: string,
  body: string,
  noteType: 'TEXT' | 'CHECKLIST' = 'TEXT',
  checklist: ChecklistItem[] = [],
): string {
  const parts: string[] = []
  if (title.trim()) parts.push(`<h1>${escapeHtml(title.trim())}</h1>`)

  if (body.trim()) {
    const lines = body.split('\n')
    let i = 0
    while (i < lines.length) {
      const line = lines[i]
      const trim = line.trim()
      if (!trim) { i++; continue }
      if (trim.startsWith('```')) {
        const code: string[] = []
        i++
        while (i < lines.length && !lines[i].trim().startsWith('```')) { code.push(escapeHtml(lines[i])); i++ }
        if (i < lines.length) i++
        parts.push(`<pre><code>${code.join('\n')}</code></pre>`)
        continue
      }
      const hm = /^(#{1,6})\s+(.+)$/.exec(trim)
      if (hm) {
        const level = Math.min(6, Math.max(1, hm[1].length))
        parts.push(`<h${level}>${inlineMarkdownToHtml(hm[2])}</h${level}>`)
        i++
        continue
      }
      if (/^[-*_]{3,}$/.test(trim)) { parts.push('<hr>'); i++; continue }
      if (trim.startsWith('> ') || trim === '>') {
        const q: string[] = []
        while (i < lines.length && (lines[i].trim().startsWith('> ') || lines[i].trim() === '>')) {
          q.push(inlineMarkdownToHtml(lines[i].trim().replace(/^>\s?/, '')))
          i++
        }
        parts.push(`<blockquote>${q.join('<br>')}</blockquote>`)
        continue
      }
      if (trim.startsWith('|') && i + 1 < lines.length && /^\|[\s:|-]+\|$/.test(lines[i + 1].trim())) {
        const cells = (row: string) => row.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map((c) => inlineMarkdownToHtml(c.trim()))
        const header = cells(lines[i])
        i += 2
        const rows: string[][] = []
        while (i < lines.length && lines[i].trim().startsWith('|')) { rows.push(cells(lines[i])); i++ }
        const ths = header.map((h) => `<th>${h}</th>`).join('')
        const trs = rows.map((r) => `<tr>${r.map((c) => `<td>${c}</td>`).join('')}</tr>`).join('')
        parts.push(`<table><thead><tr>${ths}</tr></thead><tbody>${trs}</tbody></table>`)
        continue
      }
      if (/^\s*[-*+]\s+\[([ xX])]\s+(.+)$/.test(line)) {
        const lis: string[] = []
        while (i < lines.length) {
          const m = /^\s*[-*+]\s+\[([ xX])]\s+(.+)$/.exec(lines[i])
          if (!m) break
          const checked = m[1].toLowerCase() === 'x'
          const content = inlineMarkdownToHtml(m[2])
          lis.push(checked ? `<li>☑ <s>${content}</s></li>` : `<li>☐ ${content}</li>`)
          i++
        }
        parts.push(`<ul>${lis.join('')}</ul>`)
        continue
      }
      if (/^\s*[-*+]\s+(.+)$/.test(line)) {
        const lis: string[] = []
        while (i < lines.length) {
          const m = /^\s*[-*+]\s+(.+)$/.exec(lines[i])
          if (!m) break
          lis.push(`<li>${inlineMarkdownToHtml(m[1])}</li>`)
          i++
        }
        parts.push(`<ul>${lis.join('')}</ul>`)
        continue
      }
      if (/^\s*\d+\.\s+(.+)$/.test(line)) {
        const lis: string[] = []
        while (i < lines.length) {
          const m = /^\s*\d+\.\s+(.+)$/.exec(lines[i])
          if (!m) break
          lis.push(`<li>${inlineMarkdownToHtml(m[1])}</li>`)
          i++
        }
        parts.push(`<ol>${lis.join('')}</ol>`)
        continue
      }
      const para: string[] = []
      while (
        i < lines.length &&
        lines[i].trim() &&
        !lines[i].trim().startsWith('#') &&
        !lines[i].trim().startsWith('```') &&
        !lines[i].trim().startsWith('>') &&
        !/^\s*[-*+]\s+/.test(lines[i]) &&
        !/^\s*\d+\.\s+/.test(lines[i])
      ) {
        para.push(inlineMarkdownToHtml(lines[i]))
        i++
      }
      parts.push(`<p>${para.join('<br>')}</p>`)
    }
  }

  if (checklist.length > 0 || noteType === 'CHECKLIST') {
    const sorted = [...checklist].sort((a, b) => a.sortOrder - b.sortOrder).filter((c) => c.text.trim())
    if (sorted.length > 0) {
      const lis = sorted.map((item) => {
        const content = inlineMarkdownToHtml(item.text)
        const pad = item.indentLevel > 0 ? ` style="margin-left:${item.indentLevel * 20}px"` : ''
        return item.isChecked ? `<li${pad}>☑ <s>${content}</s></li>` : `<li${pad}>☐ ${content}</li>`
      }).join('')
      parts.push(`<ul>${lis}</ul>`)
    }
  }
  return parts.join('\n')
}

export function noteToRichPlainText(title: string, body: string, checklist: ChecklistItem[] = []): string {
  const parts: string[] = []
  if (title.trim()) parts.push(title.trim())
  if (body.trim()) parts.push(body.trim())
  const sorted = [...checklist].sort((a, b) => a.sortOrder - b.sortOrder).filter((c) => c.text.trim())
  if (sorted.length > 0) {
    parts.push(sorted.map((c) => `${'  '.repeat(c.indentLevel)}${c.isChecked ? '☑' : '☐'} ${c.text}`).join('\n'))
  }
  return parts.join('\n\n')
}

// =========================================================================
// 4. Focus / Pomodoro Timer
// =========================================================================

export const FOCUS_PRESETS = [5, 15, 25, 45] as const

export function formatCountdown(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds))
  const hours = Math.floor(s / 3600)
  const mins = Math.floor((s % 3600) / 60)
  const secs = s % 60
  const p = (n: number) => String(n).padStart(2, '0')
  return hours > 0 ? `${hours}:${p(mins)}:${p(secs)}` : `${p(mins)}:${p(secs)}`
}

export function formatFocusLogEntry(minutes: number, nowMillis = Date.now()): string {
  const d = new Date(nowMillis)
  const stamp = d.toLocaleDateString('en-US', { month: 'short', day: 'numeric' }) +
    ', ' + d.toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' })
  return `- Focus session: ${Math.max(1, Math.round(minutes))} min · ${stamp}`
}

export function appendFocusLog(body: string, minutes: number, nowMillis = Date.now()): string {
  const entry = formatFocusLogEntry(minutes, nowMillis)
  const trimmed = body.trimEnd()
  if (!trimmed) return `## Focus log\n${entry}`
  if (/^## Focus log\s*$/m.test(trimmed)) return `${trimmed}\n${entry}`
  return `${trimmed}\n\n## Focus log\n${entry}`
}

// =========================================================================
// 5. One-Tap Text Cleanup Utilities
// =========================================================================

export type ListStyle = 'bullets' | 'numbered' | 'tasks' | 'plain'
export type TextCase = 'sentence' | 'title'

const LIST_PREFIX = /^(\s*)(?:[-*+]\s+(?:\[[ xX]]\s+)?|\d+[.)]\s+|[☐☑✓✔]\s+)/

export function sortLines(text: string, descending = false): string {
  const lines = text.split('\n').map((l) => l.trimEnd()).filter((l) => l.trim().length > 0)
  if (lines.length <= 1) return text
  const sorted = [...lines].sort((a, b) => {
    const cmp = a.trim().toLowerCase().localeCompare(b.trim().toLowerCase()) || a.trim().localeCompare(b.trim())
    return descending ? -cmp : cmp
  })
  return sorted.join('\n')
}

export function deduplicateLines(text: string): string {
  const seen = new Set<string>()
  const out: string[] = []
  for (const raw of text.split('\n')) {
    const trimmed = raw.trim()
    if (!trimmed) {
      if (out.length > 0 && out[out.length - 1] !== '') out.push('')
    } else if (!seen.has(trimmed.toLowerCase())) {
      seen.add(trimmed.toLowerCase())
      out.push(raw.trimEnd())
    }
  }
  while (out.length > 0 && out[out.length - 1] === '') out.pop()
  return out.join('\n')
}

export function cleanBlankLines(text: string): string {
  const out: string[] = []
  let blankRun = 0
  for (const raw of text.split('\n')) {
    const line = raw.trimEnd()
    if (!line.trim()) {
      blankRun++
      if (out.length > 0 && blankRun === 1) out.push('')
    } else {
      blankRun = 0
      out.push(line)
    }
  }
  while (out.length > 0 && out[out.length - 1] === '') out.pop()
  return out.join('\n')
}

export function convertListStyle(text: string, style: ListStyle): string {
  let num = 1
  return text.split('\n').map((raw) => {
    if (!raw.trim()) { num = 1; return '' }
    const indent = /^\s*/.exec(raw)?.[0] ?? ''
    const stripped = raw.replace(LIST_PREFIX, '').trim()
    switch (style) {
      case 'bullets': return `${indent}- ${stripped}`
      case 'numbered': return `${indent}${num++}. ${stripped}`
      case 'tasks': return `${indent}- [ ] ${stripped}`
      case 'plain': return `${indent}${stripped}`
    }
  }).join('\n')
}

export function changeCase(text: string, style: TextCase): string {
  if (!text.trim()) return text
  if (style === 'title') {
    return text.toLowerCase().replace(/\b([\p{L}\p{N}])([\p{L}\p{N}]*)/gu, (_, a: string, b: string) => a.toUpperCase() + b)
  }
  const lower = text.toLowerCase()
  let out = ''
  let capNext = true
  for (const ch of lower) {
    if (capNext && /\p{L}/u.test(ch)) {
      out += ch.toUpperCase()
      capNext = false
    } else {
      out += ch
      if (ch === '.' || ch === '!' || ch === '?' || ch === '\n') capNext = true
    }
  }
  return out
}
