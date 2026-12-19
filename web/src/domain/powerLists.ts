// Organising and list power features, a port of PowerLists.kt (Android): sub-checklists, price and
// quantity columns, voice to checklist, packing lists, smart folders, color rules, the Kanban board,
// the week view, trash auto-empty, messenger list text and Gmail label import. Keep both in step;
// powerLists.test.ts and PowerListsTest.kt use the same cases.
import { isPrivate, hasLocation, sortedChecklist, uuid, type ChecklistItem, type Note } from '../model'
import { parseSmartDate } from './smartDate'

// ---------------- Sub-checklists ----------------
export const MAX_INDENT = 3

/** Indexes of the items under [index] (items in display order). */
export function childIndexes(indents: number[], index: number): number[] {
  const level = indents[index]
  const out: number[] = []
  for (let i = index + 1; i < indents.length && indents[i] > level; i++) out.push(i)
  return out
}

export function parentIndex(indents: number[], index: number): number {
  const level = indents[index]
  if (level === 0) return -1
  for (let i = index - 1; i >= 0; i--) if (indents[i] < level) return i
  return -1
}

/** Ticking a parent ticks its children; ticking the last open child ticks the parent; unticking a child unticks its parents. */
export function toggleWithChildren(indents: number[], checked: boolean[], index: number): boolean[] {
  const out = [...checked]
  const value = !out[index]
  out[index] = value
  for (const c of childIndexes(indents, index)) out[c] = value
  let child = index
  for (;;) {
    const p = parentIndex(indents, child)
    if (p < 0) break
    out[p] = value ? childIndexes(indents, p).every((k) => out[k]) : false
    child = p
  }
  return out
}

/** toggleWithChildren for a note's checklist (any order); returns items in display order. */
export function toggleItem(items: ChecklistItem[], itemId: string): ChecklistItem[] {
  const sorted = [...items].sort((a, b) => a.sortOrder - b.sortOrder)
  const i = sorted.findIndex((c) => c.id === itemId)
  if (i < 0) return sorted
  const res = toggleWithChildren(sorted.map((c) => c.indentLevel), sorted.map((c) => c.isChecked), i)
  return sorted.map((c, k) => (c.isChecked === res[k] ? c : { ...c, isChecked: res[k] }))
}

export function nextIndent(indents: number[], index: number, deeper: boolean): number {
  const cur = indents[index]
  if (!deeper) return Math.max(0, cur - 1)
  const limit = index === 0 ? 0 : indents[index - 1] + 1
  return Math.min(cur + 1, limit, MAX_INDENT)
}

// ---------------- Price and quantity ----------------
export interface LineItem { quantity: number; name: string; unitPrice: number | null; currency: string }
export interface ListTotals { total: number; remaining: number; inCart: number; pricedItems: number; currency: string }

const CUR = '(₹|\\$|€|£|¥|Rs\\.?|INR|USD|EUR|GBP)'
const PRICE_RES = [
  new RegExp(`\\s*@\\s*${CUR}?\\s*(\\d+(?:[.,]\\d{1,2})?)\\s*$`, 'i'),
  new RegExp(`\\s*[-–:]?\\s*${CUR}\\s*(\\d+(?:[.,]\\d{1,2})?)\\s*$`, 'i'),
  /\s*[-–:]?\s*(\d+(?:[.,]\d{1,2})?)\s*(₹|\$|€|£|¥)\s*$/,
]
const LEADING_QTY = /^\s*(\d+(?:[.,]\d+)?)\s*(?:x|×|\*)\s+/i
const LEADING_COUNT = /^\s*(\d{1,3})\s+(?=\p{L})/u
const TRAILING_QTY = /\s+(?:x|×|\*)\s*(\d+(?:[.,]\d+)?)\s*$/i
const num = (s: string) => { const v = Number(s.replace(',', '.')); return Number.isFinite(v) ? v : null }
function symbol(raw: string): string {
  switch (raw.toLowerCase().replace(/\.$/, '')) {
    case 'rs': case 'inr': case '₹': return '₹'
    case 'usd': case '$': return '$'
    case 'eur': case '€': return '€'
    case 'gbp': case '£': return '£'
    default: return raw
  }
}

export function parseLineItem(text: string): LineItem {
  let rest = text.trim()
  let price: number | null = null
  let currency = ''
  for (const [i, re] of PRICE_RES.entries()) {
    const m = re.exec(rest)
    if (!m) continue
    if (i === 2) { price = num(m[1]); currency = symbol(m[2]) } else { price = num(m[2]); currency = m[1] ? symbol(m[1]) : '' }
    rest = rest.slice(0, m.index).trim()
    break
  }
  let qty = 1
  const lead = LEADING_QTY.exec(rest)
  const trail = TRAILING_QTY.exec(rest)
  if (lead) { qty = num(lead[1]) ?? 1; rest = rest.slice(lead[0].length) }
  else if (trail) { qty = num(trail[1]) ?? 1; rest = rest.slice(0, trail.index) }
  else {
    const m = LEADING_COUNT.exec(rest)
    if (m && price != null) { qty = Number(m[1]); rest = rest.slice(m[0].length) }
  }
  return { quantity: qty, name: rest.trim(), unitPrice: price, currency }
}

export function listTotals(lines: { text: string; isChecked: boolean }[]): ListTotals | null {
  let total = 0, remaining = 0, inCart = 0, priced = 0, currency = ''
  for (const l of lines) {
    const it = parseLineItem(l.text)
    if (it.unitPrice == null) continue
    const line = it.unitPrice * it.quantity
    priced++
    if (!currency) currency = it.currency
    total += line
    if (l.isChecked) inCart += line; else remaining += line
  }
  return priced ? { total, remaining, inCart, pricedItems: priced, currency } : null
}

export function money(amount: number, currency: string): string {
  const cents = Math.round(amount * 100)
  const whole = Math.trunc(cents / 100)
  const frac = Math.abs(cents % 100)
  const body = frac === 0 ? `${whole}` : `${whole}.${String(frac).padStart(2, '0')}`
  return currency + body
}

export function formatLineItem(name: string, quantity: number, unitPrice: number | null, currency: string): string {
  let s = ''
  if (quantity !== 1) s += `${quantity} x `
  s += name.trim()
  if (unitPrice != null) s += ` @ ${money(unitPrice, currency)}`
  return s
}

// ---------------- Voice to checklist ----------------
const SEPARATORS = /\s*(?:,|;|\n|\bcomma\b|\bnext item\b|\bthen\b|\band also\b|\band\b|\bplus\b)\s*/i
const FILLERS = /^(?:um+|uh+|also|okay|ok|add|buy|get|i need|we need)\s+/i
export function splitSpokenList(text: string): string[] {
  return text.split(new RegExp(SEPARATORS.source, 'gi'))
    .map((s) => s.trim().replace(/[.!?]+$/, '').replace(FILLERS, '').trim())
    .filter(Boolean)
    .map((s) => s.charAt(0).toUpperCase() + s.slice(1))
}

// ---------------- Packing lists ----------------
export type Weather = 'HOT' | 'MILD' | 'COLD' | 'RAINY' | 'SNOW'
export type Activity = 'BUSINESS' | 'BEACH' | 'HIKING' | 'BABY' | 'FORMAL' | 'FLIGHT'
export const WEATHERS: { id: Weather; label: string }[] = [
  { id: 'HOT', label: 'Hot' }, { id: 'MILD', label: 'Mild' }, { id: 'COLD', label: 'Cold' }, { id: 'RAINY', label: 'Rainy' }, { id: 'SNOW', label: 'Snow' },
]
export const ACTIVITIES: { id: Activity; label: string }[] = [
  { id: 'BUSINESS', label: 'Work' }, { id: 'BEACH', label: 'Beach' }, { id: 'HIKING', label: 'Hiking' },
  { id: 'BABY', label: 'Baby or toddler' }, { id: 'FORMAL', label: 'Formal event' }, { id: 'FLIGHT', label: 'Flying' },
]
export interface PackingItem { text: string; section: string }

export function packingList(days: number, weather: Set<Weather>, activities: Set<Activity>): PackingItem[] {
  const d = Math.min(60, Math.max(1, Math.trunc(days)))
  const laundry = d > 7
  const cd = laundry ? 7 : d
  const out: PackingItem[] = []
  const add = (section: string, ...items: string[]) => items.forEach((text) => out.push({ text, section }))
  const q = (n: number, what: string) => (n <= 1 ? what : `${what} x ${n}`)
  add('Documents', 'Phone and charger', 'Wallet and cards', 'ID or passport', 'Tickets and bookings')
  if (activities.has('FLIGHT')) add('Documents', 'Boarding pass', 'Headphones', 'Travel pillow')
  add('Clothes', q(cd + 1, 'Underwear'), q(cd + 1, 'Socks'), q(Math.trunc((cd + 1) / 2) + 1, 'Tops'), q(Math.max(1, Math.trunc(cd / 3)), 'Trousers or skirts'), 'Sleepwear')
  if (weather.has('HOT')) add('Clothes', q(Math.max(1, Math.trunc(cd / 2)), 'Shorts'), 'Sun hat', 'Sunglasses', 'Sandals')
  if (weather.has('MILD')) add('Clothes', 'Light jacket', 'Comfortable shoes')
  if (weather.has('COLD') || weather.has('SNOW')) add('Clothes', 'Warm coat', 'Sweater', 'Thermal layer', 'Scarf', 'Gloves', 'Beanie')
  if (weather.has('SNOW')) add('Clothes', 'Snow boots', 'Waterproof trousers')
  if (weather.has('RAINY')) add('Clothes', 'Umbrella', 'Rain jacket', 'Waterproof shoes')
  if (activities.has('BUSINESS')) add('Work', 'Laptop and charger', q(Math.min(d, 5), 'Work outfits'), 'Notebook and pen', 'Business cards')
  if (activities.has('FORMAL')) add('Clothes', 'Formal outfit', 'Dress shoes')
  if (activities.has('BEACH')) add('Beach', 'Swimsuit', 'Beach towel', 'Flip-flops', 'After-sun lotion')
  if (activities.has('HIKING')) add('Outdoors', 'Hiking boots', 'Day backpack', 'Water bottle', 'First-aid kit', 'Snacks')
  add('Toiletries', 'Toothbrush and toothpaste', 'Deodorant', 'Shampoo', 'Medicines', 'Glasses or contacts')
  if (weather.has('HOT') || activities.has('BEACH')) add('Toiletries', 'Sunscreen', 'Insect repellent')
  if (activities.has('BABY')) add('Baby', q(d * 6, 'Nappies'), 'Wipes', 'Baby food and snacks', q(d * 2, 'Baby outfits'), 'Favourite toy', 'Stroller or carrier')
  if (laundry) add('Other', 'Laundry bag', 'Travel detergent')
  add('Other', 'Power adapter', 'Reusable bag')
  const seen = new Set<string>()
  return out.filter((i) => { const k = i.text.toLowerCase(); if (seen.has(k)) return false; seen.add(k); return true })
}

export function packingTitle(days: number, place: string): string {
  return 'Packing' + (place.trim() ? ` for ${place.trim()}` : '') + ` (${days} day${days === 1 ? '' : 's'})`
}

// ---------------- Smart folders ----------------
export interface SmartFolder {
  id: string
  name: string
  tagIds: string[]
  text: string
  hasReminder: boolean
  hasOpenItems: boolean
  hasImages: boolean
  pinnedOnly: boolean
  noteType: 'TEXT' | 'CHECKLIST' | null
  colorKey: string | null
  withinDays: number
}

export function newSmartFolder(partial: Partial<SmartFolder> = {}): SmartFolder {
  return { id: uuid(), name: '', tagIds: [], text: '', hasReminder: false, hasOpenItems: false, hasImages: false, pinnedOnly: false, noteType: null, colorKey: null, withinDays: 0, ...partial }
}

export function describeFolder(f: SmartFolder, tagName: (id: string) => string): string {
  const parts: string[] = []
  f.tagIds.forEach((t) => parts.push(`tag ${tagName(t)}`))
  if (f.text.trim()) parts.push(`mentions "${f.text.trim()}"`)
  if (f.hasReminder) parts.push('has a reminder')
  if (f.hasOpenItems) parts.push('has open items')
  if (f.hasImages) parts.push('has images')
  if (f.pinnedOnly) parts.push('pinned')
  if (f.noteType) parts.push(f.noteType === 'CHECKLIST' ? 'checklists' : 'text notes')
  if (f.colorKey) parts.push(`color ${f.colorKey.toLowerCase()}`)
  if (f.withinDays > 0) parts.push(`last ${f.withinDays} days`)
  return parts.join(' and ') || 'every note'
}

export function folderMatches(f: SmartFolder, n: Note, tagClosure: (id: string) => Set<string>, now = Date.now()): boolean {
  if (n.isTrashed || n.isArchived || isPrivate(n)) return false
  const own = new Set(n.tagIds)
  if (f.tagIds.some((t) => ![...tagClosure(t)].some((x) => own.has(x)))) return false
  if (f.hasReminder && n.reminderTimeMillis == null && !hasLocation(n)) return false
  if (f.hasOpenItems && !n.checklist.some((c) => !c.isChecked)) return false
  if (f.hasImages && !n.attachments.some((a) => a.type === 'IMAGE' || a.type === 'DRAWING')) return false
  if (f.pinnedOnly && !n.isPinned) return false
  if (f.noteType && n.noteType !== f.noteType) return false
  if (f.colorKey && n.colorKey.toUpperCase() !== f.colorKey.toUpperCase()) return false
  if (f.withinDays > 0 && n.updatedAt < now - f.withinDays * 86_400_000) return false
  if (f.text.trim()) {
    const hay = `${n.title}\n${n.body}\n${n.checklist.map((c) => c.text).join('\n')}`.toLowerCase()
    if (f.text.toLowerCase().split(/\s+/).filter(Boolean).some((w) => !hay.includes(w))) return false
  }
  return true
}

// ---------------- Color rules ----------------
export interface ColorRule { id: string; kind: 'TEXT' | 'MENTION' | 'TAG'; value: string; colorKey: string }
const esc = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

export function ruleMatches(r: ColorRule, title: string, body: string, items: string[], tagIds: string[]): boolean {
  const v = r.value.trim()
  if (!v) return false
  const hay = `${title}\n${body}\n${items.join('\n')}`
  if (r.kind === 'TAG') return tagIds.includes(v)
  if (r.kind === 'MENTION') return new RegExp(`@${esc(v.replace(/^@/, ''))}\\b`, 'iu').test(hay)
  return new RegExp(`(?<![\\p{L}\\p{N}])${esc(v)}(?![\\p{L}\\p{N}])`, 'iu').test(hay)
}

/** The color a note shows: its own unless it is the default, then the first matching rule's. */
export function effectiveColor(n: Note, rules: ColorRule[]): string {
  if (!rules.length || n.colorKey.toUpperCase() !== 'DEFAULT' || isPrivate(n)) return n.colorKey
  const items = n.checklist.map((c) => c.text)
  return rules.find((r) => ruleMatches(r, n.title, n.body, items, n.tagIds))?.colorKey ?? n.colorKey
}

// ---------------- Kanban ----------------
export type KanbanColumn = 'TODO' | 'DOING' | 'DONE'
export const KANBAN_COLUMNS: { id: KanbanColumn; label: string }[] = [
  { id: 'TODO', label: 'To do' }, { id: 'DOING', label: 'Doing' }, { id: 'DONE', label: 'Done' },
]
export function kanbanColumn(checked: boolean[], doneAt: number | null = null): KanbanColumn {
  if (doneAt != null || (checked.length > 0 && checked.every(Boolean))) return 'DONE'
  return checked.some(Boolean) ? 'DOING' : 'TODO'
}
export function kanbanMove(checked: boolean[], target: KanbanColumn): boolean[] {
  if (target === 'DONE') return checked.map(() => true)
  if (target === 'TODO') return checked.map(() => false)
  if (checked.length < 2 && checked.every(Boolean)) return checked.map(() => false)
  if (!checked.length) return checked
  if (checked.every(Boolean)) { const o = [...checked]; o[o.length - 1] = false; return o }
  if (checked.some(Boolean)) return checked
  const o = [...checked]; o[0] = true; return o
}

// ---------------- Week view ----------------
export interface WeekEntry { noteId: string; noteTitle: string; at: number; kind: 'REMINDER' | 'ITEM'; text: string; checked: boolean }

export function weekStart(now: number, offsetWeeks = 0): number {
  const d = new Date(now)
  d.setHours(0, 0, 0, 0)
  d.setDate(d.getDate() - ((d.getDay() + 6) % 7) + offsetWeeks * 7)
  return d.getTime()
}
export function dayStart(week: number, day: number): number {
  const d = new Date(week)
  d.setDate(d.getDate() + day)
  return d.getTime()
}
const DAY_WORD = /\b(today|tonight|tomorrow|mon|tue|wed|thu|fri|sat|sun|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec|next|\d{1,2}[/.-]\d{1,2})/i

export function weekEntries(notes: Note[], week: number): WeekEntry[] {
  const end = dayStart(week, 7)
  const out: WeekEntry[] = []
  for (const n of notes) {
    if (n.isTrashed || isPrivate(n)) continue
    const title = n.title || sortedChecklist(n)[0]?.text || n.body.slice(0, 40) || 'Untitled'
    if (n.reminderTimeMillis != null && n.reminderTimeMillis >= week && n.reminderTimeMillis < end) {
      out.push({ noteId: n.id, noteTitle: title, at: n.reminderTimeMillis, kind: 'REMINDER', text: title, checked: false })
    }
    if (n.isArchived) continue
    for (const c of n.checklist) {
      if (!DAY_WORD.test(c.text)) continue
      const m = parseSmartDate(c.text, week - 1)
      if (!m || !DAY_WORD.test(m.phrase)) continue
      if (m.triggerAtMillis >= week && m.triggerAtMillis < end) out.push({ noteId: n.id, noteTitle: title, at: m.triggerAtMillis, kind: 'ITEM', text: c.text, checked: c.isChecked })
    }
  }
  return out.sort((a, b) => a.at - b.at)
}

// ---------------- Trash auto-empty ----------------
export const DAY = 86_400_000
export function trashPlan(trashed: Map<string, number>, days: number, warned: Record<string, number>, now: number): { toWarn: string[]; toDelete: string[] } {
  if (days <= 0) return { toWarn: [], toDelete: [] }
  const warnAt = Math.max(0, days - 1) * DAY
  const toWarn: string[] = [], toDelete: string[] = []
  for (const [id, at] of trashed) {
    const age = now - at
    const w = warned[id]
    if (w != null && age >= days * DAY && now - w >= DAY) toDelete.push(id)
    else if (w == null && age >= warnAt) toWarn.push(id)
  }
  return { toWarn, toDelete }
}

// ---------------- Messenger text ----------------
export function messengerText(n: Pick<Note, 'title' | 'body' | 'checklist'>, includeTicked = true): string {
  const lines: string[] = []
  if (n.title.trim()) lines.push(n.title.trim())
  if (n.body.trim()) { if (lines.length) lines.push(''); lines.push(n.body.trim()) }
  const items = [...n.checklist].sort((a, b) => a.sortOrder - b.sortOrder).filter((c) => includeTicked || !c.isChecked)
  if (items.length) {
    if (lines.length) lines.push('')
    for (const c of items) lines.push(`${'    '.repeat(Math.min(3, Math.max(0, c.indentLevel)))}${c.isChecked ? '✅' : '⬜'} ${c.text.trim()}`)
  }
  return lines.join('\n').trimEnd()
}
export function telegramShareUrl(text: string): string {
  return `https://t.me/share/url?url=${encodeURIComponent(' ')}&text=${encodeURIComponent(text)}`
}

// ---------------- Gmail label import ----------------
export const GMAIL_DEFAULT_LABEL = 'MyKeep'
export const gmailFingerprint = (messageId: string) => `gmail-label:${messageId}`
export interface GmailDraft { fingerprint: string; title: string; body: string; sourceUrl: string; sourceLabel: string }
export function gmailDraft(messageId: string, threadId: string, subject: string, from: string, date: string, text: string): GmailDraft {
  const sender = from.split('<')[0].trim().replace(/^"|"$/g, '') || from
  let body = ''
  if (sender) body += `From: ${sender}\n`
  if (date.trim()) body += `Date: ${date.trim()}\n`
  if (body) body += '\n'
  body += text.trim().replace(/\n{3,}/g, '\n\n').slice(0, 20_000)
  const subj = subject.trim() || '(no subject)'
  return { fingerprint: gmailFingerprint(messageId), title: subj, body, sourceUrl: `https://mail.google.com/mail/u/0/#all/${threadId}`, sourceLabel: `Gmail: ${subj.slice(0, 60)}` }
}
export function htmlToText(html: string): string {
  return html
    .replace(/<(script|style)[^>]*>[\s\S]*?<\/\1>/gi, '')
    .replace(/<br\s*\/?>|<\/p>|<\/div>|<\/li>|<\/tr>|<\/h[1-6]>/gi, '\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'")
    .split('\n').map((l) => l.trim()).join('\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

// ---------------- Storage ----------------
export function humanBytes(bytes: number): string {
  if (bytes >= 2 ** 30) return `${(bytes / 2 ** 30).toFixed(1)} GB`
  if (bytes >= 2 ** 20) return `${(bytes / 2 ** 20).toFixed(1)} MB`
  if (bytes >= 2 ** 10) return `${Math.trunc(bytes / 2 ** 10)} KB`
  return `${bytes} B`
}
export const COMPRESS_OVER = 600 * 1024
export const MAX_SIDE = 1600
export const BLOCK_DURATIONS = [15, 30, 45, 60, 90, 120]
