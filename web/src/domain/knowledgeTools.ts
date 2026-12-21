// Port of com.example.domain.KnowledgeTools: Quick-Peek linked notes, Spending & receipt totals,
// and Reusable text snippets. Pure functions mirrored 1:1 with Android.
import { isPrivate, sortedChecklist, type Note, type Tag } from '../model'

// ------------------------------------------------------------------ 1. Quick-Peek linked notes

export interface QuickPeekPreview {
  noteId: string
  title: string
  isPrivate: boolean
  bodyPreview: string
  checklistPreview: { text: string; isChecked: boolean }[]
  totalChecklistCount: number
  tagNames: string[]
  attachmentCount: number
  updatedAt: number
  colorKey: string
}

const MAX_PREVIEW_CHARS = 600
const MAX_CHECKLIST_PREVIEW = 12

/** Builds a read-only peek preview for a linked note. Locked/sensitive notes are always masked. */
export function buildQuickPeek(note: Note, tags: Tag[] = []): QuickPeekPreview {
  if (isPrivate(note)) {
    return {
      noteId: note.id,
      title: 'Locked note',
      isPrivate: true,
      bodyPreview: '',
      checklistPreview: [],
      totalChecklistCount: 0,
      tagNames: [],
      attachmentCount: 0,
      updatedAt: note.updatedAt,
      colorKey: note.colorKey,
    }
  }
  const byId = new Map(tags.map((t) => [t.id, t.name]))
  const tagNames = [...new Set(note.tagIds.map((id) => byId.get(id)).filter((x): x is string => !!x))]
  const trimmed = note.body.trim()
  const bodyPreview = trimmed.length > MAX_PREVIEW_CHARS ? `${trimmed.slice(0, MAX_PREVIEW_CHARS).trimEnd()}…` : trimmed
  const items = sortedChecklist(note).filter((c) => c.text.trim())
  return {
    noteId: note.id,
    title: note.title.trim() || 'Untitled note',
    isPrivate: false,
    bodyPreview,
    checklistPreview: items.slice(0, MAX_CHECKLIST_PREVIEW).map((c) => ({ text: c.text.trim(), isChecked: c.isChecked })),
    totalChecklistCount: items.length,
    tagNames,
    attachmentCount: note.attachments.length,
    updatedAt: note.updatedAt,
    colorKey: note.colorKey,
  }
}

// ------------------------------------------------------------------ 2. Spending & receipt totals

export type SpendingPeriod = 'all' | 'this_month' | 'last_30_days' | 'this_year'

export const SPENDING_PERIODS: { id: SpendingPeriod; label: string }[] = [
  { id: 'all', label: 'All time' },
  { id: 'this_month', label: 'This month' },
  { id: 'last_30_days', label: 'Last 30 days' },
  { id: 'this_year', label: 'This year' },
]

export interface ExpenseEntry {
  noteId: string
  noteTitle: string
  label: string
  currency: string
  amount: number
  timestamp: number
  monthKey: string
  monthLabel: string
  tagIds: string[]
}

export interface CurrencyTotal {
  currency: string
  total: number
  count: number
  formatted: string
}

export interface MonthSpending {
  monthKey: string
  monthLabel: string
  totals: CurrencyTotal[]
  entryCount: number
}

export interface TagSpending {
  tagId: string | null
  tagName: string
  totals: CurrencyTotal[]
  entryCount: number
}

export interface SpendingSummary {
  entries: ExpenseEntry[]
  byCurrency: CurrencyTotal[]
  byMonth: MonthSpending[]
  byTag: TagSpending[]
  noteCount: number
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
const DAY_MS = 86_400_000
const MAX_AMOUNT = 1_000_000_000_000

// Matches prefix currency (₹25,000 / Rs. 1,200 / $49.99 / USD 120) or suffix (450 AED / 2500 INR / 500₹).
const AMOUNT_RE = /(?:(₹|\$|€|£|¥|\bRs\.|\bUS\$|\b(?:Rs|INR|USD|EUR|GBP|JPY|AED|SGD|AUD|CAD)\b)\s*(\d{1,3}(?:,\d{2,3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)(?![\p{L}\p{N}])|(?<![\p{L}\p{N}])(\d{1,3}(?:,\d{2,3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*(₹|\b(?:INR|USD|EUR|GBP|JPY|AED|SGD|AUD|CAD)\b)(?![\p{L}\p{N}]))/giu
const LEADING_MARKUP = /^\s*(?:[-*+•]\s+(?:\[[ xX]]\s+)?|\d+[.)]\s+|#{1,6}\s+|>\s+)*/

export function normalizeCurrency(raw: string): string {
  const key = raw.trim().toUpperCase().replace(/\.$/, '')
  if (key === '₹' || key === 'RS' || key === 'INR') return '₹'
  if (key === '$' || key === 'US$' || key === 'USD') return '$'
  if (key === '€' || key === 'EUR') return '€'
  if (key === '£' || key === 'GBP') return '£'
  if (key === '¥' || key === 'JPY') return '¥'
  return key
}

function formatWesternInt(n: number): string {
  const s = String(n)
  let out = ''
  for (let i = 0; i < s.length; i++) {
    const fromRight = s.length - i
    if (i > 0 && fromRight % 3 === 0) out += ','
    out += s[i]
  }
  return out
}

function formatIndianInt(n: number): string {
  const s = String(n)
  if (s.length <= 3) return s
  const last3 = s.slice(-3)
  const head = s.slice(0, -3)
  let out = ''
  for (let i = 0; i < head.length; i++) {
    const fromRight = head.length - i
    if (i > 0 && fromRight % 2 === 0) out += ','
    out += head[i]
  }
  return `${out},${last3}`
}

/** Formats a currency total cleanly (Indian comma grouping for ₹, 3-digit grouping otherwise). */
export function formatMoney(currency: string, amount: number): string {
  const roundedCents = Math.round(Math.abs(amount) * 100)
  const whole = Math.floor(roundedCents / 100)
  const cents = roundedCents % 100
  const grouped = currency === '₹' ? formatIndianInt(whole) : formatWesternInt(whole)
  const num = cents === 0 ? grouped : `${grouped}.${String(cents).padStart(2, '0')}`
  const sign = amount < 0 ? '-' : ''
  const spacer = currency.length > 1 ? ' ' : ''
  return `${sign}${currency}${spacer}${num}`
}

const round2 = (v: number) => Math.round(v * 100) / 100

/** Extracts currency amounts and cleaned labels from a single line of text. */
export function extractLineAmounts(line: string, fallbackLabel: string): { currency: string; amount: number; label: string }[] {
  if (!line.trim()) return []
  const matches = [...line.matchAll(AMOUNT_RE)]
  if (!matches.length) return []
  const cleaned = line
    .replace(AMOUNT_RE, ' ')
    .replace(LEADING_MARKUP, '')
    .replace(/[*_`~]+/g, '')
    .replace(/\s+/g, ' ')
    .replace(/^[\s:\-–—·|(),;]+|[\s:\-–—·|(),;]+$/g, '')
    .slice(0, 80) || fallbackLabel
  const out: { currency: string; amount: number; label: string }[] = []
  for (const m of matches) {
    const rawCurr = m[1] || m[4] || ''
    const rawNum = m[2] || m[3] || ''
    const amount = Number(rawNum.replace(/,/g, ''))
    if (!Number.isFinite(amount) || amount <= 0 || amount >= MAX_AMOUNT) continue
    out.push({ currency: normalizeCurrency(rawCurr), amount: round2(amount), label: cleaned })
  }
  return out
}

function aggregateCurrencies(list: ExpenseEntry[]): CurrencyTotal[] {
  const map = new Map<string, { total: number; count: number }>()
  for (const e of list) {
    const cur = map.get(e.currency) ?? { total: 0, count: 0 }
    cur.total += e.amount
    cur.count += 1
    map.set(e.currency, cur)
  }
  return [...map.entries()]
    .map(([currency, { total, count }]) => {
      const sum = round2(total)
      return { currency, total: sum, count, formatted: formatMoney(currency, sum) }
    })
    .sort((a, b) => b.count - a.count || b.total - a.total)
}

/** Computes spending totals across non-trashed, non-private notes. */
export function summarizeSpending(
  notes: Note[],
  tags: Tag[],
  period: SpendingPeriod = 'all',
  tagId: string | null = null,
  nowMillis = Date.now(),
): SpendingSummary {
  const nowDate = new Date(nowMillis)
  const nowYear = nowDate.getFullYear()
  const nowMonth = nowDate.getMonth()
  const tagNameById = new Map(tags.map((t) => [t.id, t.name]))

  const entries: ExpenseEntry[] = []
  for (const n of notes) {
    if (n.isTrashed || isPrivate(n)) continue
    if (tagId && !n.tagIds.includes(tagId)) continue
    const ts = n.createdAt > 0 ? n.createdAt : n.updatedAt
    const d = new Date(ts)
    const y = d.getFullYear()
    const m = d.getMonth()
    const inPeriod = period === 'all'
      || (period === 'this_month' && y === nowYear && m === nowMonth)
      || (period === 'last_30_days' && ts >= nowMillis - 30 * DAY_MS)
      || (period === 'this_year' && y === nowYear)
    if (!inPeriod) continue

    const noteTitle = n.title.trim() || 'Untitled note'
    const monthKey = `${String(y).padStart(4, '0')}-${String(m + 1).padStart(2, '0')}`
    const monthLabel = `${MONTHS[m]} ${y}`
    const lines = [
      ...(n.title.trim() ? [n.title] : []),
      ...n.body.split('\n'),
      ...sortedChecklist(n).map((c) => c.text),
    ]
    for (const line of lines) {
      for (const hit of extractLineAmounts(line, noteTitle)) {
        entries.push({
          noteId: n.id,
          noteTitle,
          label: hit.label,
          currency: hit.currency,
          amount: hit.amount,
          timestamp: ts,
          monthKey,
          monthLabel,
          tagIds: n.tagIds,
        })
      }
    }
  }

  entries.sort((a, b) => b.timestamp - a.timestamp || b.amount - a.amount)
  const byCurrency = aggregateCurrencies(entries)

  const monthMap = new Map<string, ExpenseEntry[]>()
  for (const e of entries) {
    const bucket = monthMap.get(e.monthKey) ?? []
    bucket.push(e)
    monthMap.set(e.monthKey, bucket)
  }
  const byMonth: MonthSpending[] = [...monthMap.entries()]
    .sort((a, b) => b[0].localeCompare(a[0]))
    .map(([monthKey, list]) => ({
      monthKey,
      monthLabel: list[0].monthLabel,
      totals: aggregateCurrencies(list),
      entryCount: list.length,
    }))

  const tagMap = new Map<string | null, ExpenseEntry[]>()
  for (const e of entries) {
    if (!e.tagIds.length) {
      const bucket = tagMap.get(null) ?? []
      bucket.push(e)
      tagMap.set(null, bucket)
    } else {
      for (const tid of e.tagIds) {
        const bucket = tagMap.get(tid) ?? []
        bucket.push(e)
        tagMap.set(tid, bucket)
      }
    }
  }
  const byTag: TagSpending[] = [...tagMap.entries()]
    .map(([tid, list]) => ({
      tagId: tid,
      tagName: tid == null ? 'Untagged' : tagNameById.get(tid) ?? 'Tag',
      totals: aggregateCurrencies(list),
      entryCount: list.length,
    }))
    .sort((a, b) => {
      const sa = a.totals.reduce((acc, t) => acc + t.total, 0)
      const sb = b.totals.reduce((acc, t) => acc + t.total, 0)
      return sb - sa || a.tagName.toLowerCase().localeCompare(b.tagName.toLowerCase())
    })

  return {
    entries,
    byCurrency,
    byMonth,
    byTag,
    noteCount: new Set(entries.map((e) => e.noteId)).size,
  }
}

// ------------------------------------------------------------------ 3. Reusable text snippets

export interface TextSnippet {
  id: string
  title: string
  trigger: string
  body: string
  category: string
  isBuiltIn?: boolean
}

export const BUILT_IN_SNIPPETS: TextSnippet[] = [
  { id: 'snip_action', title: 'Action item', trigger: 'action', body: '- [ ] **Owner:** Next step (due date)', category: 'Work', isBuiltIn: true },
  { id: 'snip_call', title: 'Call notes', trigger: 'call', body: '**Call with:** \n**Summary:** \n**Follow-up:** \n- [ ] ', category: 'Work', isBuiltIn: true },
  { id: 'snip_decision', title: 'Decision log', trigger: 'decision', body: '> **Decision:** \n> **Why:** \n> **Owner:** ', category: 'Work', isBuiltIn: true },
  { id: 'snip_signoff', title: 'Email sign-off', trigger: 'signoff', body: 'Thanks,\n', category: 'Personal', isBuiltIn: true },
  { id: 'snip_pros_cons', title: 'Pros & cons', trigger: 'pros', body: '### Pros\n- \n\n### Cons\n- ', category: 'Personal', isBuiltIn: true },
]

export function normalizeTrigger(raw: string): string {
  return raw.trim().toLowerCase().replace(/[^a-z0-9_-]+/g, '').slice(0, 24)
}

export function filterSnippets(snippets: TextSnippet[], query: string): TextSnippet[] {
  const q = query.trim().toLowerCase()
  if (!q) return snippets
  return snippets
    .map((s) => {
      const trig = s.trigger.toLowerCase()
      const title = s.title.toLowerCase()
      const cat = s.category.toLowerCase()
      const body = s.body.toLowerCase()
      const rank = trig.startsWith(q) ? 0
        : title.startsWith(q) ? 1
        : (title.includes(q) || trig.includes(q)) ? 2
        : (cat.includes(q) || body.includes(q)) ? 3
        : -1
      return [rank, s] as const
    })
    .filter(([r]) => r >= 0)
    .sort((a, b) => a[0] - b[0] || a[1].title.toLowerCase().localeCompare(b[1].title.toLowerCase()))
    .map(([, s]) => s)
}

export function upsertSnippet(list: TextSnippet[], snippet: TextSnippet): TextSnippet[] {
  const title = snippet.title.trim()
  const body = snippet.body.replace(/\s+$/, '')
  if (!title || !body.trim()) return list
  const clean: TextSnippet = {
    ...snippet,
    title,
    trigger: normalizeTrigger(snippet.trigger) || normalizeTrigger(title),
    body,
    category: snippet.category.trim() || 'Personal',
    isBuiltIn: Boolean(snippet.isBuiltIn),
  }
  const idx = list.findIndex((x) => x.id === clean.id)
  if (idx >= 0) {
    const next = [...list]
    next[idx] = clean
    return next
  }
  return [...list, clean]
}

export function deleteSnippet(list: TextSnippet[], id: string): TextSnippet[] {
  return list.filter((s) => s.id !== id)
}

export function encodeSnippets(list: TextSnippet[]): string {
  return JSON.stringify(list)
}

/** Decodes stored JSON; null/empty returns [BUILT_IN_SNIPPETS], while explicit `"[]"` stays empty. */
export function decodeSnippets(raw: string | null | undefined): TextSnippet[] {
  if (!raw || !raw.trim()) return [...BUILT_IN_SNIPPETS]
  try {
    const arr = JSON.parse(raw)
    if (!Array.isArray(arr)) return [...BUILT_IN_SNIPPETS]
    const out: TextSnippet[] = []
    for (const o of arr) {
      if (!o || typeof o !== 'object') continue
      const id = String(o.id ?? '').trim()
      const title = String(o.title ?? '').trim()
      const body = String(o.body ?? '')
      if (!id || !title || !body.trim()) continue
      out.push({
        id,
        title,
        trigger: normalizeTrigger(String(o.trigger ?? '')) || normalizeTrigger(title),
        body,
        category: String(o.category ?? '').trim() || 'Personal',
        isBuiltIn: Boolean(o.isBuiltIn),
      })
    }
    return out
  } catch {
    return [...BUILT_IN_SNIPPETS]
  }
}
