// Ports of the Android domain helpers: Recurrence, DuplicateFinder, Timeline, NoteLinks,
// GroceryAisles, VersionDiff, TextStats and AutoArchive.
import { isPrivate, sortedChecklist, type ChecklistItem, type Note } from '../model'

// ---------------- Recurrence ----------------
export type Recurrence = { kind: 'DAILY' } | { kind: 'WEEKLY'; dayOfWeek: number } | { kind: 'MONTHLY'; dayOfMonth: number }
// dayOfWeek uses java.util.Calendar numbering: 1 = Sunday … 7 = Saturday.

export function parseRecurrence(raw: string | null | undefined): Recurrence | null {
  if (!raw?.trim()) return null
  const [k, v] = raw.trim().split(':')
  const n = parseInt(v ?? '', 10)
  switch (k.toUpperCase()) {
    case 'DAILY': return { kind: 'DAILY' }
    case 'WEEKLY': return n >= 1 && n <= 7 ? { kind: 'WEEKLY', dayOfWeek: n } : null
    case 'MONTHLY': return n >= 1 && n <= 31 ? { kind: 'MONTHLY', dayOfMonth: n } : null
    default: return null
  }
}

export function encodeRecurrence(r: Recurrence): string {
  return r.kind === 'DAILY' ? 'DAILY' : r.kind === 'WEEKLY' ? `WEEKLY:${r.dayOfWeek}` : `MONTHLY:${r.dayOfMonth}`
}

export const DAY_NAMES = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday']

export function describeRecurrence(r: Recurrence): string {
  return r.kind === 'DAILY' ? 'Resets every day'
    : r.kind === 'WEEKLY' ? `Resets every ${DAY_NAMES[r.dayOfWeek - 1]}`
    : `Resets monthly on day ${r.dayOfMonth}`
}

export function recurrenceShortLabel(r: Recurrence): string {
  return r.kind === 'DAILY' ? 'Daily' : r.kind === 'WEEKLY' ? `Weekly · ${DAY_NAMES[r.dayOfWeek - 1].slice(0, 3)}` : `Monthly · ${r.dayOfMonth}`
}

export function nextResetAfter(r: Recurrence, afterMillis: number): number {
  const d = new Date(afterMillis)
  d.setHours(0, 0, 0, 0)
  d.setDate(d.getDate() + 1)
  const dim = (x: Date) => new Date(x.getFullYear(), x.getMonth() + 1, 0).getDate()
  if (r.kind === 'WEEKLY') while (d.getDay() + 1 !== r.dayOfWeek) d.setDate(d.getDate() + 1)
  if (r.kind === 'MONTHLY') while (d.getDate() !== Math.min(r.dayOfMonth, dim(d))) d.setDate(d.getDate() + 1)
  return d.getTime()
}

export function uncheckMarkdownTasks(body: string): string {
  return body.replace(/^(\s*[-*+]\s+)\[[xX]]/gm, '$1[ ]')
}

// ---------------- Duplicates ----------------
export function normalizeWords(text: string): string {
  return text.toLowerCase().replace(/\[[ xX]]/g, ' ').replace(/[^\p{L}\p{N}]+/gu, ' ').trim()
}

export function wordSet(n: Note): Set<string> {
  const text = `${n.title} ${n.body} ${n.checklist.map((c) => c.text).join(' ')}`
  return new Set(normalizeWords(text).split(' ').filter(Boolean))
}

export function similarity(a: Set<string>, b: Set<string>): number {
  if (!a.size || !b.size) return 0
  let inter = 0
  for (const w of a) if (b.has(w)) inter++
  return inter / (a.size + b.size - inter)
}

export interface DuplicateGroup { primary: Note; duplicates: Note[]; similarity: number }

export function findDuplicates(notes: Note[], threshold = 0.8): DuplicateGroup[] {
  const cands = notes.filter((n) => !n.isTrashed && !isPrivate(n)).map((n) => [n, wordSet(n)] as const).filter(([, s]) => s.size > 0)
  const parent = cands.map((_, i) => i)
  const find = (i: number): number => { while (parent[i] !== i) { parent[i] = parent[parent[i]]; i = parent[i] } return i }
  const score = cands.map(() => 1)
  for (let i = 0; i < cands.length; i++) {
    for (let j = i + 1; j < cands.length; j++) {
      const a = cands[i][1], b = cands[j][1]
      if (Math.min(a.size, b.size) / Math.max(a.size, b.size) < threshold) continue
      const s = similarity(a, b)
      if (s >= threshold) {
        const ri = find(i), rj = find(j)
        const combined = Math.min(score[ri], score[rj], s)
        if (ri !== rj) parent[rj] = ri
        score[find(i)] = combined
      }
    }
  }
  const groups = new Map<number, Note[]>()
  cands.forEach(([n], i) => { const r = find(i); groups.set(r, [...(groups.get(r) ?? []), n]) })
  return [...groups.entries()].filter(([, m]) => m.length > 1).map(([root, m]) => {
    const sorted = [...m].sort((x, y) => Number(y.isPinned) - Number(x.isPinned) || y.updatedAt - x.updatedAt)
    return { primary: sorted[0], duplicates: sorted.slice(1), similarity: score[root] }
  }).sort((a, b) => b.similarity - a.similarity)
}

const markdownTask = /^\s*[-*+]\s+\[([ xX])]\s*(.*)$/

export interface MergedContent { title: string; body: string; checklist: { text: string; isChecked: boolean; indentLevel: number }[]; tagIds: string[] }

export function mergeNotes(primary: Note, others: Note[]): MergedContent {
  const title = primary.title || others.find((o) => o.title.trim())?.title || ''
  const isList = primary.noteType === 'CHECKLIST'
  const bodyLines = primary.body.split('\n')
  const checklist = sortedChecklist(primary).map((c) => ({ text: c.text, isChecked: c.isChecked, indentLevel: c.indentLevel }))
  const seen = new Set([...bodyLines.map(normalizeWords), ...checklist.map((c) => normalizeWords(c.text))].filter(Boolean))
  for (const o of others) {
    const extra: string[] = []
    for (const line of o.body.split('\n')) {
      const k = normalizeWords(line)
      if (!k || seen.has(k)) continue
      seen.add(k)
      if (isList) {
        const t = markdownTask.exec(line)
        if (t) checklist.push({ text: t[2], isChecked: t[1].trim() !== '', indentLevel: 0 })
        else checklist.push({ text: line.trim().replace(/^- /, '').replace(/^\* /, '').trim(), isChecked: false, indentLevel: 0 })
      } else extra.push(line)
    }
    for (const item of sortedChecklist(o)) {
      const k = normalizeWords(item.text)
      if (!k || seen.has(k)) continue
      seen.add(k)
      if (isList) checklist.push({ text: item.text, isChecked: item.isChecked, indentLevel: item.indentLevel })
      else extra.push('  '.repeat(item.indentLevel) + `- [${item.isChecked ? 'x' : ' '}] ` + item.text)
    }
    if (extra.length) {
      if (bodyLines.some((l) => l.trim())) bodyLines.push('')
      bodyLines.push(...extra)
    }
  }
  const body = bodyLines.join('\n').replace(/^\n+|\n+$/g, '')
  const tagIds = [...new Set([primary, ...others].flatMap((n) => n.tagIds))]
  return { title, body, checklist, tagIds }
}

// ---------------- Timeline ----------------
export function startOfDay(ms: number): number {
  const d = new Date(ms)
  d.setHours(0, 0, 0, 0)
  return d.getTime()
}

export function groupTimeline(notes: Note[], field: 'CREATED' | 'EDITED'): { dayStart: number; notes: Note[] }[] {
  const stamp = (n: Note) => (field === 'CREATED' ? n.createdAt : n.updatedAt)
  const map = new Map<number, Note[]>()
  for (const n of notes) {
    if (n.isTrashed) continue
    const k = startOfDay(stamp(n))
    map.set(k, [...(map.get(k) ?? []), n])
  }
  return [...map.entries()].sort((a, b) => b[0] - a[0]).map(([dayStart, ns]) => ({ dayStart, notes: ns.sort((a, b) => stamp(b) - stamp(a)) }))
}

// ---------------- Note links ----------------
const LINK_RE = /\[\[([^[\]\n]+)]]/g
export const normalizeTitle = (t: string) => t.trim().replace(/\s+/g, ' ').toLowerCase()

export function extractLinkTargets(text: string): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  for (const m of text.matchAll(LINK_RE)) {
    const t = m[1].trim()
    if (t && !seen.has(normalizeTitle(t))) { seen.add(normalizeTitle(t)); out.push(t) }
  }
  return out
}

const linkableText = (n: Pick<Note, 'body' | 'checklist'>) => [n.body, ...n.checklist.map((c) => c.text)].join('\n')

/** Normalized set of link targets already written across [note]'s body and checklist items. */
export function linkedTitleKeys(note: Pick<Note, 'body' | 'checklist'>): Set<string> {
  return new Set(extractLinkTargets(linkableText(note)).map(normalizeTitle))
}

/** True when [text] already contains a `[[...]]` link matching [targetTitle]. */
export function hasNoteLink(text: string, targetTitle: string): boolean {
  const key = normalizeTitle(targetTitle)
  return !!key && extractLinkTargets(text).some((t) => normalizeTitle(t) === key)
}

/**
 * True when [targetTitle] cannot be added as a new link on [note]: blank, matches [note.title]
 * (self-link), or is already linked in [note.body] or [note.checklist].
 */
export function noteAlreadyLinks(note: Pick<Note, 'title' | 'body' | 'checklist'>, targetTitle: string): boolean {
  const key = normalizeTitle(targetTitle)
  if (!key) return true
  if (note.title.trim() && normalizeTitle(note.title) === key) return true
  return linkedTitleKeys(note).has(key)
}

/**
 * Appends `[[targetTitle]]` (with optional [prefix]) to [note.body], or returns null when already
 * linked, blank, or matching [note.title].
 */
export function appendLinkIfMissing(note: Pick<Note, 'title' | 'body' | 'checklist'>, targetTitle: string, prefix = ''): string | null {
  const trimmed = targetTitle.trim()
  if (noteAlreadyLinks(note, trimmed)) return null
  const link = `${prefix}[[${trimmed}]]`
  return note.body.trim() ? `${note.body.replace(/\s+$/, '')}\n\n${link}` : link
}

export function resolveLink(target: string, notes: Note[]): Note | null {
  const key = normalizeTitle(target)
  if (!key) return null
  return notes.filter((n) => !n.isTrashed && n.title.trim() && normalizeTitle(n.title) === key).sort((a, b) => b.updatedAt - a.updatedAt)[0] ?? null
}

export function outgoingLinks(note: Note, notes: Note[]): { target: string; note: Note | null }[] {
  const selfKey = normalizeTitle(note.title)
  return extractLinkTargets(linkableText(note))
    .filter((t) => !selfKey || normalizeTitle(t) !== selfKey)
    .map((t) => ({ target: t, note: resolveLink(t, notes) }))
    .filter((l) => l.note?.id !== note.id)
}

export function backlinks(note: Note, notes: Note[]): Note[] {
  const key = normalizeTitle(note.title)
  if (!key) return []
  return notes.filter((o) => !o.isTrashed && o.id !== note.id && extractLinkTargets(linkableText(o)).some((t) => normalizeTitle(t) === key)).sort((a, b) => b.updatedAt - a.updatedAt)
}

export function renameLinks(text: string, oldTitle: string, newTitle: string): string {
  const oldKey = normalizeTitle(oldTitle)
  if (!oldKey || !newTitle.trim() || !text.includes('[[')) return text
  return text.replace(LINK_RE, (m, t: string) => (normalizeTitle(t) === oldKey ? `[[${newTitle.trim()}]]` : m))
}

export function activeLinkQuery(text: string, cursor: number): { start: number; query: string } | null {
  if (cursor < 2 || cursor > text.length) return null
  const before = text.slice(0, cursor)
  const open = before.lastIndexOf('[[')
  if (open < 0) return null
  const typed = before.slice(open + 2)
  if (typed.includes('\n') || typed.includes(']]') || typed.includes('[') || typed.length > 80) return null
  return { start: open, query: typed }
}

export function linkSuggestions(query: string, notes: Note[], excludeId: string | null, limit = 6, excludeTitles?: Set<string>): Note[] {
  const key = normalizeTitle(query)
  const seen = new Set<string>()
  const cands = notes.filter((n) => !n.isTrashed && n.title.trim() && n.id !== excludeId && !isPrivate(n)).filter((n) => {
    const k = normalizeTitle(n.title)
    if (seen.has(k) || excludeTitles?.has(k)) return false
    seen.add(k)
    return true
  })
  if (!key) return cands.sort((a, b) => b.updatedAt - a.updatedAt).slice(0, limit)
  return cands.map((n) => {
    const t = normalizeTitle(n.title)
    const rank = t.startsWith(key) ? 0 : t.split(' ').some((w) => w.startsWith(key)) ? 1 : t.includes(key) ? 2 : -1
    return [rank, n] as const
  }).filter(([r]) => r >= 0).sort((a, b) => a[0] - b[0] || b[1].updatedAt - a[1].updatedAt).map(([, n]) => n).slice(0, limit)
}

// ---------------- Grocery aisles ----------------
export const AISLES = ['Produce', 'Bakery', 'Meat & seafood', 'Dairy & eggs', 'Deli', 'Pantry', 'Spices & baking', 'Breakfast', 'Snacks & sweets', 'Drinks', 'Frozen', 'Household', 'Personal care', 'Baby & pet', 'Other'] as const
const AISLE_WORDS: string[][] = [
  ['produce', 'apple', 'banana', 'orange', 'lemon', 'lime', 'grape', 'berry', 'berries', 'strawberr', 'blueberr', 'raspberr', 'melon', 'watermelon', 'pear', 'peach', 'plum', 'mango', 'pineapple', 'kiwi', 'avocado', 'tomato', 'potato', 'sweet potato', 'onion', 'garlic', 'ginger', 'carrot', 'celery', 'cucumber', 'lettuce', 'spinach', 'kale', 'greens', 'salad', 'arugula', 'broccoli', 'cauliflower', 'cabbage', 'pepper', 'zucchini', 'squash', 'mushroom', 'herbs', 'cilantro', 'parsley', 'basil', 'mint', 'scallion', 'leek', 'eggplant', 'aubergine', 'corn', 'beans green', 'green beans', 'asparagus', 'fruit', 'veg'],
  ['bread', 'sourdough', 'baguette', 'bagel', 'croissant', 'bun', 'buns', 'roll', 'rolls', 'muffin', 'tortilla', 'pita', 'naan', 'cake', 'pastry', 'donut', 'doughnut', 'loaf'],
  ['chicken', 'beef', 'steak', 'pork', 'bacon', 'sausage', 'ham', 'lamb', 'turkey', 'mince', 'ground beef', 'fish', 'salmon', 'tuna steak', 'cod', 'shrimp', 'prawn', 'seafood', 'meat', 'tofu', 'tempeh'],
  ['milk', 'oat milk', 'almond milk', 'soy milk', 'cream', 'sour cream', 'butter', 'cheese', 'cheddar', 'mozzarella', 'parmesan', 'feta', 'yogurt', 'yoghurt', 'egg', 'eggs', 'kefir', 'creamer'],
  ['deli', 'salami', 'prosciutto', 'hummus', 'olives', 'dip', 'rotisserie'],
  ['pantry', 'rice', 'pasta', 'spaghetti', 'noodle', 'flour tortilla', 'quinoa', 'oats', 'lentil', 'chickpea', 'beans', 'canned', 'tin', 'soup', 'stock', 'broth', 'sauce', 'tomato sauce', 'passata', 'ketchup', 'mustard', 'mayo', 'mayonnaise', 'vinegar', 'olive oil', 'oil', 'peanut butter', 'jam', 'honey', 'syrup', 'nuts', 'tuna', 'soy sauce'],
  ['salt', 'black pepper', 'spice', 'cumin', 'paprika', 'cinnamon', 'oregano', 'flour', 'sugar', 'baking', 'baking soda', 'baking powder', 'yeast', 'vanilla', 'cocoa'],
  ['cereal', 'granola', 'muesli', 'porridge', 'pancake'],
  ['snack', 'chips', 'crisps', 'crackers', 'popcorn', 'chocolate', 'candy', 'cookies', 'biscuits', 'pretzel', 'bar', 'bars'],
  ['coffee', 'coffee beans', 'tea', 'juice', 'soda', 'water', 'sparkling', 'beer', 'wine', 'kombucha', 'drink', 'drinks'],
  ['frozen', 'ice cream', 'ice', 'pizza', 'fries', 'peas'],
  ['paper towel', 'toilet paper', 'toilet roll', 'kitchen roll', 'tissues', 'detergent', 'laundry', 'dish soap', 'dishwasher', 'sponge', 'trash bag', 'bin bag', 'foil', 'cling', 'batteries', 'light bulb', 'cleaner', 'bleach'],
  ['shampoo', 'conditioner', 'soap', 'toothpaste', 'toothbrush', 'floss', 'deodorant', 'razor', 'lotion', 'sunscreen', 'medication', 'medicine', 'vitamins', 'toiletries', 'plasters', 'band-aid'],
  ['diaper', 'nappies', 'nappy', 'wipes', 'formula', 'baby', 'dog', 'cat', 'pet', 'litter'],
]
const AISLE_INDEX = AISLE_WORDS.flatMap((ws, i) => ws.map((w) => [w, i] as const)).sort((a, b) => b[0].length - a[0].length)

export function classifyAisle(text: string): number {
  const n = ' ' + text.toLowerCase().replace(/[^a-z0-9\- ]/g, ' ').replace(/\s+/g, ' ').trim() + ' '
  for (const [w, i] of AISLE_INDEX) if (n.includes(' ' + w)) return i
  return AISLES.length - 1
}

export function sortByAisle(items: ChecklistItem[], checkedLast = true): ChecklistItem[] {
  return items.map((it, i) => ({ it, i })).sort((a, b) =>
    (checkedLast ? Number(a.it.isChecked) - Number(b.it.isChecked) : 0) || classifyAisle(a.it.text) - classifyAisle(b.it.text) || a.i - b.i,
  ).map((x) => x.it)
}

// ---------------- Version diff ----------------
export type DiffLine = { kind: 'SAME' | 'ADDED' | 'REMOVED'; text: string }
export function diffLines(oldText: string, newText: string, maxLines = 400): DiffLine[] {
  const a = oldText.split('\n').slice(0, maxLines), b = newText.split('\n').slice(0, maxLines)
  const n = a.length, m = b.length
  const lcs = Array.from({ length: n + 1 }, () => new Int32Array(m + 1))
  for (let i = n - 1; i >= 0; i--) for (let j = m - 1; j >= 0; j--) lcs[i][j] = a[i] === b[j] ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1])
  const out: DiffLine[] = []
  let i = 0, j = 0
  while (i < n && j < m) {
    if (a[i] === b[j]) { out.push({ kind: 'SAME', text: a[i] }); i++; j++ }
    else if (lcs[i + 1][j] >= lcs[i][j + 1]) out.push({ kind: 'REMOVED', text: a[i++] })
    else out.push({ kind: 'ADDED', text: b[j++] })
  }
  while (i < n) out.push({ kind: 'REMOVED', text: a[i++] })
  while (j < m) out.push({ kind: 'ADDED', text: b[j++] })
  return out
}

// ---------------- Text stats ----------------
export function textStats(text: string) {
  const words = (text.match(/[\p{L}\p{N}][\p{L}\p{N}'’-]*/gu) ?? []).length
  return { words, characters: text.length, readingMinutes: words === 0 ? 0 : Math.ceil(words / 230) }
}

// ---------------- Auto-archive ----------------
export const DAY_MS = 86_400_000
export function staleNotes(notes: Note[], afterMonths: number, now = Date.now()): Note[] {
  if (afterMonths <= 0) return []
  const cutoff = now - afterMonths * 30 * DAY_MS
  return notes.filter((n) =>
    !n.isArchived && !n.isTrashed && !n.isPinned && !isPrivate(n) && !n.isGeofenceActive &&
    (n.reminderTimeMillis == null || n.reminderTimeMillis < now) &&
    Math.max(n.lastOpenedAt, n.updatedAt, n.createdAt) < cutoff)
}

/** Text of a note for search, copy and export. */
export function noteSearchText(n: Note): string {
  return [n.title, n.body, ...n.checklist.map((c) => c.text), ...n.attachments.map((a) => `${a.caption} ${a.transcript}`), n.locationName ?? '', n.locationAddress ?? ''].join('\n')
}

export function noteAsPlainText(n: Note): string {
  const lines: string[] = []
  if (n.title.trim()) lines.push(n.title.trim(), '')
  if (n.body.trim()) lines.push(n.body.trim())
  if (n.noteType === 'CHECKLIST') for (const c of sortedChecklist(n)) lines.push('  '.repeat(c.indentLevel) + (c.isChecked ? '☑ ' : '☐ ') + c.text)
  return lines.join('\n').trim()
}
