// Messaging and capture helpers shared with the Android app (com.example.domain.CaptureTools).
// Pure functions only, so both apps behave the same and the logic is unit tested on each side:
// WhatsApp lists and replies, WhatsApp chat exports, tap-to-act text, Google Maps places,
// slash commands, expiry dates, "On this day" and share-by-QR payloads.
import { deflateSync, inflateSync, strFromU8, strToU8 } from 'fflate'
import { isPrivate, type ChecklistItem, type Note } from '../model'

// ---------------------------------------------------------------------------------------------
// 1. Send a checklist to WhatsApp, and tick items off from a pasted reply
// ---------------------------------------------------------------------------------------------

export const BOX_OPEN = '☐'
export const BOX_TICKED = '☑'

/** "*Groceries*\n☐ Milk\n☑ Eggs": WhatsApp shows *text* in bold. Nested items keep their indent. */
export function checklistToWhatsApp(title: string, items: Pick<ChecklistItem, 'text' | 'isChecked' | 'indentLevel'>[]): string {
  const lines = items.filter((i) => i.text.trim()).map((i) => `${'    '.repeat(Math.max(0, i.indentLevel))}${i.isChecked ? BOX_TICKED : BOX_OPEN} ${i.text.trim()}`)
  const head = title.trim() ? `*${title.trim()}*\n` : ''
  return head + lines.join('\n')
}

/** Plain text of any note for WhatsApp: a list uses boxes, a text note is sent as written. */
export function noteToWhatsApp(note: Pick<Note, 'title' | 'body' | 'noteType' | 'checklist'>): string {
  if (note.noteType === 'CHECKLIST' || note.checklist.length > 0) {
    const items = [...note.checklist].sort((a, b) => a.sortOrder - b.sortOrder)
    const list = checklistToWhatsApp(note.title, items)
    return note.body.trim() ? `${list}\n\n${note.body.trim()}` : list
  }
  return [note.title.trim() ? `*${note.title.trim()}*` : '', note.body.trim()].filter(Boolean).join('\n')
}

/** wa.me link that opens WhatsApp (app or web) with [text] ready to send; [phone] picks the chat. */
export function whatsAppSendUrl(text: string, phone?: string): string {
  const to = phone ? whatsAppNumber(phone) : ''
  return `https://wa.me/${to}?text=${encodeURIComponent(text)}`
}

const TICK_MARKS = /^(?:[☑✅✔✓☒]|\[[xX]]|\(x\)|\+)\s*/
const OPEN_MARKS = /^(?:[☐⬜□◻]|\[ ]|-\s*\[ ])\s*/
const DONE_WORDS = /^(?:done|got|bought|picked up|picked|ticked|tick|check(?:ed)?|have|finished|completed|added)\b[\s:,-]*/i
const DONE_SUFFIX = /[\s,-]*(?:done|got it|bought|✅|✔️?|✓|☑️?)\s*$/i
const WHATSAPP_PREFIX = /^\u200e?\[?\d{1,4}[/.-]\d{1,2}[/.-]\d{1,4},?\s+\d{1,2}[:.]\d{2}(?:[:.]\d{2})?(?:\s?[apAP]\.?\s?[mM]\.?)?]?\s*(?:-\s*)?(?:[^:]{1,40}:\s)?/

export function normalizeItem(s: string): string {
  return s.toLowerCase().normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/[*_~`"'’.!?]/g, '').replace(/\s+/g, ' ').trim()
}

const singular = (w: string) => w.replace(/(?:es|s)$/, '')

function sameThing(phrase: string, item: string): boolean {
  if (!phrase || !item) return false
  if (phrase === item) return true
  if (singular(phrase) === singular(item)) return true
  // "milk" ticks "Milk (2 litres)"; "2 litres of milk" ticks "milk". Short words must match exactly.
  const short = phrase.length < item.length ? phrase : item
  const long = phrase.length < item.length ? item : phrase
  if (short.length < 3) return false
  return new RegExp(`(^|\\W)${short.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}(es|s)?($|\\W)`).test(long)
}

export interface ReplyMatch { itemId: string; text: string; phrase: string }

/**
 * Items a WhatsApp reply says are done. Understands ticked boxes from a forwarded list
 * ("☑ Milk", "✅ eggs", "[x] bread"), "got milk and eggs", "done: rice, dal", "bread ✅" and,
 * line by line, a plain item name on its own. Lines with an empty box are left alone.
 */
export function matchReply(reply: string, items: ChecklistItem[]): ReplyMatch[] {
  const open = items.filter((i) => !i.isChecked && i.text.trim())
  const found = new Map<string, ReplyMatch>()
  const tryPhrase = (phrase: string, exactOnly: boolean) => {
    const p = normalizeItem(phrase)
    if (!p) return
    for (const it of open) {
      if (found.has(it.id)) continue
      const t = normalizeItem(it.text)
      if (exactOnly ? singular(p) === singular(t) : sameThing(p, t)) {
        found.set(it.id, { itemId: it.id, text: it.text, phrase: phrase.trim() })
      }
    }
  }
  for (const raw of reply.split(/\r?\n/)) {
    let line = raw.replace(WHATSAPP_PREFIX, '').trim()
    if (!line || OPEN_MARKS.test(line)) continue
    let marked = false
    if (TICK_MARKS.test(line)) { line = line.replace(TICK_MARKS, ''); marked = true }
    else if (DONE_WORDS.test(line)) { line = line.replace(DONE_WORDS, ''); marked = true }
    else if (DONE_SUFFIX.test(line)) { line = line.replace(DONE_SUFFIX, ''); marked = true }
    if (!line) continue
    const parts = marked ? line.split(/\s*(?:,|;|&|\+|\band\b|\balso\b)\s*/i) : [line]
    for (const part of parts) tryPhrase(part.replace(/^(?:the|some|a|an)\s+/i, ''), !marked)
  }
  return [...found.values()]
}

// ---------------------------------------------------------------------------------------------
// 2. Import a WhatsApp chat export (.txt, or the .zip WhatsApp shares)
// ---------------------------------------------------------------------------------------------

export interface ChatMessage { date: string; time: string; sender: string; text: string }

// Android: "19/12/2026, 10:15 - Mum: Milk"   iPhone: "[19/12/26, 10:15:30 AM] Mum: Milk"
const ANDROID_LINE = /^(\d{1,4}[/.-]\d{1,2}[/.-]\d{1,4}),?\s+(\d{1,2}[:.]\d{2}(?:[:.]\d{2})?(?:\s?[apAP]\.?\s?[mM]\.?)?)\s+-\s+(.*)$/
const IOS_LINE = /^\[(\d{1,4}[/.-]\d{1,2}[/.-]\d{1,4}),?\s+(\d{1,2}[:.]\d{2}(?:[:.]\d{2})?(?:\s?[apAP]\.?\s?[mM]\.?)?)]\s+(.*)$/
const SKIP_TEXT = /^(?:<media omitted>|<attached: .*>|.*\b(?:image|video|audio|sticker|gif|document) omitted|this message was deleted|you deleted this message|null|<this message was edited>|missed (?:voice|video) call)$/i

export function parseWhatsAppChat(raw: string): ChatMessage[] {
  const out: ChatMessage[] = []
  let last: ChatMessage | null = null
  for (const rawLine of raw.replace(/^\uFEFF/, '').split(/\r?\n/)) {
    const line = rawLine.replace(/[\u200e\u200f\u202a-\u202e]/g, '')
    const m = ANDROID_LINE.exec(line) ?? IOS_LINE.exec(line)
    if (m) {
      const rest = m[3]
      const colon = rest.indexOf(': ')
      // No "Name: " means a system line ("Mum added Dad", "Messages are end-to-end encrypted").
      if (colon <= 0 || colon > 60) { last = null; continue }
      last = { date: m[1], time: m[2].replace(/\s+/g, ' '), sender: rest.slice(0, colon).trim(), text: rest.slice(colon + 2) }
      out.push(last)
    } else if (last) {
      last.text += '\n' + line
    }
  }
  return out
    .map((m) => ({ ...m, text: m.text.replace(/\s*<This message was edited>\s*$/i, '').trim() }))
    .filter((m) => m.text && !SKIP_TEXT.test(m.text))
}

/** "WhatsApp Chat with Family Groceries.txt" → "Family Groceries". */
export function chatNameFromFile(fileName: string): string {
  const base = fileName.replace(/\.(txt|zip)$/i, '').replace(/^WhatsApp Chat (?:with |- )?/i, '').trim()
  return base || 'WhatsApp chat'
}

/** The chat as a note: one line per message, grouped under each day. */
export function chatToNoteBody(messages: ChatMessage[]): string {
  const lines: string[] = []
  let day = ''
  for (const m of messages) {
    if (m.date !== day) { if (lines.length) lines.push(''); lines.push(`### ${m.date}`); day = m.date }
    lines.push(`**${m.sender}** ${m.time}: ${m.text.replace(/\n/g, '\n    ')}`)
  }
  return lines.join('\n')
}

/** The chat as a shopping or to-do list: one item per line of every message, without repeats. */
export function chatToChecklistItems(messages: ChatMessage[]): { text: string; isChecked: boolean }[] {
  const seen = new Set<string>()
  const out: { text: string; isChecked: boolean }[] = []
  for (const m of messages) {
    for (const rawLine of m.text.split('\n')) {
      let line = rawLine.trim()
      let ticked = false
      if (TICK_MARKS.test(line)) { ticked = true; line = line.replace(TICK_MARKS, '') }
      line = line.replace(OPEN_MARKS, '').replace(/^(?:[-*•·]|\d+[.)])\s+/, '').trim()
      const key = normalizeItem(line)
      if (!key) continue
      if (seen.has(key)) {
        if (ticked) { const prev = out.find((o) => normalizeItem(o.text) === key); if (prev) prev.isChecked = true }
        continue
      }
      seen.add(key)
      out.push({ text: line, isChecked: ticked })
    }
  }
  return out
}

// ---------------------------------------------------------------------------------------------
// 3. Tap-to-act text: phone numbers, addresses and UPI IDs
// ---------------------------------------------------------------------------------------------

export type ActionKind = 'phone' | 'upi' | 'address'
export interface TextAction { kind: ActionKind; value: string }

const UPI_HANDLES = new Set(('okaxis okhdfcbank okicici oksbi ybl ibl axl paytm upi apl ptyes ptaxis pthdfc ptsbi icici hdfcbank sbi axisbank ' +
  'kotak yesbank yesbankltd freecharge jupiteraxis fbl airtel waicici wahdfcbank waaxis wasbi idfcfirst idfcbank indus rbl federal ' +
  'barodampay unionbankofindia pnb cnrb boi kbl kvb aubank equitas dbs hsbc sc citi citigold timecosmos abfspay axisb yapl rapl ikwik pockets ezeepay jio ' +
  'superyes naviaxis slice tapicici kmbl postbank mahb ubi uboi allbank indianbank iob idbi cboi ucobank psb dlb tjsb dcb csbpay').split(' '))

const PHONE = /(?<![\w/@.:-])(\+?\d[\d ()-]{6,18}\d)(?![\w/@-]|\.\d)/g
const UPI = /(?<![\w.@-])([a-zA-Z0-9][a-zA-Z0-9._-]{1,255})@([a-zA-Z][a-zA-Z0-9]{1,30})(?![\w.@-]*\.[a-zA-Z]{2,})(?![\w@-])/g
const ADDRESS_WORDS = /\b(road|rd|street|st|avenue|ave|lane|ln|marg|nagar|sector|colony|layout|cross|main|floor|flat|apartment|apt|building|bldg|tower|block|society|chs|phase|plot|near|opp|opposite|behind|highway|hwy|boulevard|blvd|drive|dr|chowk|bazaar|bazar|gali|wadi|vihar|enclave|park|estate)\b/i
const PIN_OR_ZIP = /\b(\d{3}\s?\d{3}|\d{5}(?:-\d{4})?)\b/

function looksLikeDateOrTime(s: string): boolean {
  return /^\d{1,4}[-/.]\d{1,2}[-/.]\d{1,4}$/.test(s.trim()) || /^\d{1,2}:\d{2}/.test(s.trim())
}

/** Digits for wa.me: keeps a +country code; a bare 10-digit number is taken as Indian (+91). */
export function whatsAppNumber(phone: string): string {
  const plus = phone.trim().startsWith('+')
  let digits = phone.replace(/\D/g, '')
  if (plus) return digits
  if (digits.startsWith('00')) return digits.slice(2)
  if (digits.length === 11 && digits.startsWith('0')) digits = digits.slice(1)
  if (digits.length === 10) return '91' + digits
  return digits
}

/** Phone numbers, UPI IDs and street addresses found in [text], each once, in reading order. */
export function findActions(text: string, limit = 6): TextAction[] {
  const found: (TextAction & { at: number })[] = []
  const seen = new Set<string>()
  const add = (kind: ActionKind, value: string, at: number) => {
    const key = kind + ':' + (kind === 'phone' ? value.replace(/\D/g, '').slice(-10) : value.toLowerCase())
    if (seen.has(key)) return
    seen.add(key)
    found.push({ kind, value, at })
  }
  for (const m of text.matchAll(UPI)) {
    if (UPI_HANDLES.has(m[2].toLowerCase())) add('upi', `${m[1]}@${m[2]}`, m.index ?? 0)
  }
  for (const m of text.matchAll(PHONE)) {
    const v = m[1].trim()
    const digits = v.replace(/\D/g, '')
    if (digits.length < 8 || digits.length > 15 || looksLikeDateOrTime(v)) continue
    // A run of digits inside an address ("560 034") or an amount isn't a phone number.
    if (!v.startsWith('+') && digits.length < 10 && !/[-() ]/.test(v)) continue
    if (/^\d{3}\s\d{3}$/.test(v)) continue
    add('phone', v, m.index ?? 0)
  }
  let offset = 0
  for (const rawLine of text.split('\n')) {
    const line = rawLine.replace(/^\s*(?:[-*•]|\d+[.)])\s+/, '').replace(/^\s*(?:address|addr|location|venue)\s*[:-]\s*/i, '')
    const labelled = /^\s*(?:address|addr|location|venue)\s*[:-]/i.test(rawLine)
    const clean = line.replace(/[*_`]/g, '').trim()
    const hasWords = ADDRESS_WORDS.test(clean)
    const hasCode = PIN_OR_ZIP.test(clean) && /[a-zA-Z]{3,}/.test(clean)
    if (clean.length >= 8 && clean.length <= 200 && !/https?:\/\//.test(clean) && (labelled || (hasWords && (hasCode || /\d/.test(clean) && clean.includes(','))))) {
      add('address', clean.replace(/[\s,]+$/, ''), offset)
    }
    offset += rawLine.length + 1
  }
  return found.sort((a, b) => a.at - b.at).slice(0, limit).map(({ kind, value }) => ({ kind, value }))
}

export const telUrl = (phone: string) => `tel:${phone.replace(/[^\d+]/g, '')}`
export const mapsSearchUrl = (q: string) => `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(q)}`
export function directionsUrl(place: { name?: string | null; address?: string | null; lat?: number | null; lng?: number | null }): string {
  const dest = place.lat != null && place.lng != null ? `${place.lat},${place.lng}` : [place.name, place.address].filter((x) => x && x.trim()).join(', ')
  return `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(dest)}`
}
export const upiPayUrl = (id: string, name = '') => `upi://pay?pa=${encodeURIComponent(id)}${name ? `&pn=${encodeURIComponent(name)}` : ''}&cu=INR`

// ---------------------------------------------------------------------------------------------
// 5. Google Maps places shared to MyKeep
// ---------------------------------------------------------------------------------------------

export interface MapsPlace { name: string; address: string; url: string; lat: number | null; lng: number | null }

const MAPS_URL = /https?:\/\/(?:maps\.app\.goo\.gl\/\S+|goo\.gl\/maps\/\S+|(?:www\.)?google\.[a-z.]+\/maps\S*|maps\.google\.[a-z.]+\/\S*|g\.co\/kgs\/\S+)/i

/**
 * A place shared from Google Maps. Maps shares "Name\nAddress\nhttps://maps.app.goo.gl/…" (newer
 * versions put it all on one line, or send just the link); full links carry the name and
 * coordinates themselves. Null when the text has no Maps link.
 */
export function parseMapsShare(text: string | null | undefined, subject?: string | null): MapsPlace | null {
  if (!text) return null
  const m = MAPS_URL.exec(text)
  if (!m) return null
  const url = m[0].replace(/[).,]+$/, '')
  let lat: number | null = null
  let lng: number | null = null
  let name = ''
  const at = /@(-?\d{1,2}\.\d+),(-?\d{1,3}\.\d+)/.exec(url) ?? /[?&](?:q|query|ll|destination)=(-?\d{1,2}\.\d+),\s*(-?\d{1,3}\.\d+)/.exec(url) ?? /!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)/.exec(url)
  if (at) { lat = Number(at[1]); lng = Number(at[2]) }
  const place = /\/maps\/place\/([^/@?]+)/.exec(url)
  if (place) name = decodeURIComponent(place[1].replace(/\+/g, ' '))
  const q = /[?&](?:q|query)=([^&]+)/.exec(url)
  if (!name && q && !at) name = decodeURIComponent(q[1].replace(/\+/g, ' '))

  const before = text.slice(0, m.index).replace(/\s+$/, '')
  const after = text.slice(m.index + m[0].length).trim()
  const lines = [before, after].join('\n').split(/\r?\n/).map((l) => l.trim()).filter(Boolean)
  let address = ''
  if (lines.length >= 2) { name = name || lines[0]; address = lines.slice(1).join(', ') }
  else if (lines.length === 1) {
    const one = lines[0]
    const comma = one.indexOf(',')
    if (name) address = one.startsWith(name) ? one.slice(name.length).replace(/^[\s,·-]+/, '') : one
    else if (comma > 0) { name = one.slice(0, comma).trim(); address = one.slice(comma + 1).trim() }
    else name = one
  }
  if (!name && subject?.trim()) name = subject.trim()
  if (!name) name = 'Place from Google Maps'
  if (address === name) address = ''
  return { name, address, url, lat, lng }
}

// ---------------------------------------------------------------------------------------------
// 9. Slash commands
// ---------------------------------------------------------------------------------------------

export interface SlashCommand { id: string; label: string; hint: string; keywords: string }
export const SLASH_COMMANDS: SlashCommand[] = [
  { id: 'checklist', label: 'Checklist item', hint: '- [ ] ', keywords: 'todo task check box list' },
  { id: 'date', label: "Today's date", hint: '19 Dec 2026', keywords: 'today day' },
  { id: 'time', label: 'Current time', hint: '14:30', keywords: 'now clock' },
  { id: 'tomorrow', label: "Tomorrow's date", hint: 'date', keywords: 'next day' },
  { id: 'h1', label: 'Heading', hint: '# ', keywords: 'title heading1 big' },
  { id: 'h2', label: 'Subheading', hint: '## ', keywords: 'heading2 section' },
  { id: 'bullet', label: 'Bulleted list', hint: '- ', keywords: 'list ul dot' },
  { id: 'numbered', label: 'Numbered list', hint: '1. ', keywords: 'ol ordered number' },
  { id: 'table', label: 'Table', hint: '3 columns', keywords: 'grid columns rows' },
  { id: 'quote', label: 'Quote', hint: '> ', keywords: 'blockquote citation' },
  { id: 'code', label: 'Code block', hint: '```', keywords: 'pre monospace codeblock' },
  { id: 'divider', label: 'Divider', hint: '---', keywords: 'line hr rule separator' },
  { id: 'link', label: 'Link to a note', hint: '[[ ]]', keywords: 'note wiki backlink' },
  { id: 'expiry', label: 'Expiry date', hint: 'Expires: …', keywords: 'expires valid until renew passport warranty insurance' },
  { id: 'template', label: 'Insert a template', hint: 'pick one', keywords: 'template preset' },
  { id: 'snippet', label: 'Insert a snippet', hint: 'reusable text', keywords: 'snippet snip block boilerplate address phrase' },
]

/** The "/query" being typed at [cursor], when it starts a line or follows a space. */
export function slashQuery(text: string, cursor: number): { start: number; query: string } | null {
  const before = text.slice(0, cursor)
  const m = /(^|[\s])\/([a-zA-Z0-9]{0,12})$/.exec(before)
  if (!m) return null
  return { start: cursor - m[2].length - 1, query: m[2].toLowerCase() }
}

export function matchSlash(query: string): SlashCommand[] {
  const q = query.toLowerCase()
  if (!q) return SLASH_COMMANDS
  return SLASH_COMMANDS.filter((c) => c.id.startsWith(q) || c.label.toLowerCase().includes(q) || c.keywords.split(' ').some((k) => k.startsWith(q)))
}

export function formatDay(ms: number): string {
  const d = new Date(ms)
  return `${d.getDate()} ${MONTHS[d.getMonth()]} ${d.getFullYear()}`
}
const pad = (n: number) => String(n).padStart(2, '0')

/**
 * Replaces "/query" (from [start] to [cursor]) with the command's text. Line commands (heading,
 * checklist…) go at the start of the line. "template" returns `needsTemplate` for the caller.
 */
export function applySlash(id: string, text: string, start: number, cursor: number, now = Date.now()): { text: string; cursor: number; needsTemplate?: boolean; needsSnippet?: boolean } {
  const head = text.slice(0, start)
  const tail = text.slice(cursor)
  const atLineStart = head === '' || head.endsWith('\n')
  const lineBreak = atLineStart ? '' : '\n'
  const insert = (s: string, caretBack = 0) => ({ text: head + s + tail, cursor: head.length + s.length - caretBack })
  const d = new Date(now)
  switch (id) {
    case 'checklist': return insert(`${lineBreak}- [ ] `)
    case 'h1': return insert(`${lineBreak}# `)
    case 'h2': return insert(`${lineBreak}## `)
    case 'bullet': return insert(`${lineBreak}- `)
    case 'numbered': return insert(`${lineBreak}1. `)
    case 'quote': return insert(`${lineBreak}> `)
    case 'divider': return insert(`${lineBreak}---\n`)
    case 'code': return insert(`${lineBreak}\`\`\`\n\n\`\`\``, 4)
    case 'table': return insert(`${lineBreak}| Column 1 | Column 2 | Column 3 |\n| --- | --- | --- |\n|  |  |  |\n`, 13)
    case 'link': return insert('[[]]', 2)
    case 'date': return insert(formatDay(now))
    case 'tomorrow': return insert(formatDay(now + 86_400_000))
    case 'time': return insert(`${pad(d.getHours())}:${pad(d.getMinutes())}`)
    case 'expiry': return insert(`${lineBreak}Expires: ${formatDay(new Date(d.getFullYear() + 1, d.getMonth(), d.getDate()).getTime())}`)
    case 'template': return { text: head + tail, cursor: head.length, needsTemplate: true }
    case 'snippet': return { text: head + tail, cursor: head.length, needsSnippet: true }
    default: return { text, cursor }
  }
}

// ---------------------------------------------------------------------------------------------
// 10. Expiry tracker: "Expires: 12 Mar 2027" in a note
// ---------------------------------------------------------------------------------------------

export const EXPIRY_WARN_DAYS = 30
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
const EXPIRY_LINE = /^[ \t>*_-]*(?:expires?(?: on)?|expiry(?: date)?|exp(?:\.|iry)?|valid (?:until|till|upto|up to)|renew(?:al)? (?:by|on|date)|due for renewal)\s*[:\-–]?\s*\**\s*(.+?)\s*\**\s*$/im

function monthIndex(s: string): number {
  return MONTHS.findIndex((m) => s.toLowerCase().startsWith(m.toLowerCase()))
}

/** Reads a date: 2027-03-12, 12/03/2027 (day first), 12 Mar 2027, March 12, 2027, 03/2027, Mar 2027. */
export function parseLooseDate(raw: string): number | null {
  const s = raw.trim().replace(/(\d)(st|nd|rd|th)\b/gi, '$1').replace(/,/g, ' ').replace(/\s+/g, ' ')
  const make = (y: number, m: number, d: number) => {
    if (y < 100) y += 2000
    if (m < 0 || m > 11 || d < 1 || d > 31 || y < 1900 || y > 2200) return null
    const t = new Date(y, m, d, 9, 0, 0, 0)
    return t.getMonth() === m ? t.getTime() : null
  }
  let m = /^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})\b/.exec(s)
  if (m) return make(+m[1], +m[2] - 1, +m[3])
  m = /^(\d{1,2})[-/.](\d{1,2})[-/.](\d{2,4})\b/.exec(s)
  if (m) return make(+m[3], +m[2] - 1, +m[1])
  m = /^(\d{1,2})[-/.](\d{4})\b/.exec(s) ?? /^(\d{1,2})[-/.](\d{2})$/.exec(s)
  if (m) { const y = +m[2] < 100 ? +m[2] + 2000 : +m[2]; return make(y, +m[1] - 1, new Date(y, +m[1], 0).getDate()) }
  m = /^(\d{1,2}) ([a-zA-Z]{3,9})\.? (\d{2,4})\b/.exec(s)
  if (m && monthIndex(m[2]) >= 0) return make(+m[3], monthIndex(m[2]), +m[1])
  m = /^([a-zA-Z]{3,9})\.? (\d{1,2}) (\d{4})\b/.exec(s)
  if (m && monthIndex(m[1]) >= 0) return make(+m[3], monthIndex(m[1]), +m[2])
  m = /^([a-zA-Z]{3,9})\.? (\d{4})\b/.exec(s)
  if (m && monthIndex(m[1]) >= 0) { const mi = monthIndex(m[1]); return make(+m[2], mi, new Date(+m[2], mi + 1, 0).getDate()) }
  return null
}

/** The expiry date written in a note ("Expires: …", "Valid until …"), at 9:00 that day. */
export function noteExpiry(note: Pick<Note, 'title' | 'body' | 'checklist'>): number | null {
  for (const text of [note.body, ...note.checklist.map((c) => c.text), note.title]) {
    const m = EXPIRY_LINE.exec(text ?? '')
    if (m) { const t = parseLooseDate(m[1]); if (t != null) return t }
  }
  return null
}

/** Writes (or replaces) the note's "Expires:" line. */
export function withExpiryLine(body: string, expiry: number | null): string {
  const lines = body.split('\n')
  const i = lines.findIndex((l) => { const m = EXPIRY_LINE.exec(l); return !!m && parseLooseDate(m[1]) != null })
  if (expiry == null) { if (i >= 0) lines.splice(i, 1); return lines.join('\n').replace(/^\n+/, '') }
  const line = `Expires: ${formatDay(expiry)}`
  if (i >= 0) { lines[i] = line; return lines.join('\n') }
  return body.trim() ? `${line}\n${body}` : line
}

/** When to remind: 30 days before at 9:00, or tomorrow 9:00 if that's already past. Null once expired. */
export function expiryReminderTime(expiry: number, now: number): number | null {
  if (expiry <= now) return null
  const warn = expiry - EXPIRY_WARN_DAYS * 86_400_000
  if (warn > now) return warn
  const t = new Date(now)
  const tomorrow = new Date(t.getFullYear(), t.getMonth(), t.getDate() + 1, 9, 0).getTime()
  return Math.min(tomorrow, expiry)
}

export function daysUntil(expiry: number, now: number): number {
  const a = new Date(now); const b = new Date(expiry)
  return Math.round((Date.UTC(b.getFullYear(), b.getMonth(), b.getDate()) - Date.UTC(a.getFullYear(), a.getMonth(), a.getDate())) / 86_400_000)
}

export function expiryLabel(expiry: number, now: number): string {
  const d = daysUntil(expiry, now)
  if (d < -1) return `Expired ${-d} days ago`
  if (d === -1) return 'Expired yesterday'
  if (d === 0) return 'Expires today'
  if (d === 1) return 'Expires tomorrow'
  if (d <= 60) return `Expires in ${d} days`
  return `Expires ${formatDay(expiry)}`
}

export type ExpiryState = 'expired' | 'soon' | 'later'
export const expiryState = (expiry: number, now: number): ExpiryState =>
  daysUntil(expiry, now) < 0 ? 'expired' : daysUntil(expiry, now) <= EXPIRY_WARN_DAYS ? 'soon' : 'later'

export interface ExpiringNote { note: Note; expiry: number }
export function expiringNotes(notes: Note[]): ExpiringNote[] {
  return notes
    .filter((n) => !n.isTrashed)
    .map((n) => ({ note: n, expiry: isPrivate(n) ? null : noteExpiry(n) }))
    .filter((x): x is ExpiringNote => x.expiry != null)
    .sort((a, b) => a.expiry - b.expiry)
}

/** Notes that should get an automatic reminder now: a future expiry, no reminder, not handled before. */
export function expiryRemindersToSet(notes: Note[], handled: Set<string>, now: number): { id: string; key: string; at: number }[] {
  const out: { id: string; key: string; at: number }[] = []
  for (const { note, expiry } of expiringNotes(notes)) {
    const key = `${note.id}@${expiry}`
    if (handled.has(key) || note.reminderTimeMillis != null) continue
    const at = expiryReminderTime(expiry, now)
    if (at != null) out.push({ id: note.id, key, at })
  }
  return out
}

// ---------------------------------------------------------------------------------------------
// 11. On this day
// ---------------------------------------------------------------------------------------------

export interface OnThisDay { note: Note; yearsAgo: number }
/** Notes written on today's date in earlier years, newest first. Private and trashed notes are skipped. */
export function onThisDay(notes: Note[], now: number, limit = 5): OnThisDay[] {
  const today = new Date(now)
  return notes
    .filter((n) => !n.isTrashed && !isPrivate(n) && n.createdAt > 0)
    .map((n) => ({ note: n, d: new Date(n.createdAt) }))
    .filter(({ d }) => d.getMonth() === today.getMonth() && d.getDate() === today.getDate() && d.getFullYear() < today.getFullYear())
    .map(({ note, d }) => ({ note, yearsAgo: today.getFullYear() - d.getFullYear() }))
    .sort((a, b) => a.yearsAgo - b.yearsAgo || b.note.createdAt - a.note.createdAt)
    .slice(0, limit)
}
export const yearsAgoLabel = (n: number) => (n === 1 ? '1 year ago' : `${n} years ago`)
export const dayKey = (ms: number) => { const d = new Date(ms); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` }

// ---------------------------------------------------------------------------------------------
// 13. Share via QR: the note travels inside a link to the web app
// ---------------------------------------------------------------------------------------------

export const WEB_APP_URL = 'https://ddastoor.github.io/MyKeep/'
/** QR codes hold about 2,900 bytes; a payload past this is cut down. */
export const QR_MAX_PAYLOAD = 2100

export interface QrNote { t: string; b: string; c?: [string, 0 | 1][] }

export function qrNoteOf(note: Pick<Note, 'title' | 'body' | 'checklist' | 'noteType'>): QrNote {
  const q: QrNote = { t: note.title, b: note.body }
  if (note.noteType === 'CHECKLIST' || note.checklist.length) {
    q.c = [...note.checklist].sort((a, b) => a.sortOrder - b.sortOrder).filter((c) => c.text.trim()).map((c) => [c.text, c.isChecked ? 1 : 0])
  }
  return q
}

export function base64UrlEncode(bytes: Uint8Array): string {
  let s = ''
  for (const b of bytes) s += String.fromCharCode(b)
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}
export function base64UrlDecode(s: string): Uint8Array {
  const b = atob(s.replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((s.length + 3) % 4))
  return Uint8Array.from(b, (c) => c.charCodeAt(0))
}

/** The note packed into a link: raw-deflated JSON in base64url, cut down to fit a QR code. */
export function qrLink(note: Pick<Note, 'title' | 'body' | 'checklist' | 'noteType'>): { url: string; truncated: boolean } {
  const q = qrNoteOf(note)
  let truncated = false
  const pack = (x: QrNote) => base64UrlEncode(deflateSync(strToU8(JSON.stringify(x)), { level: 9 }))
  let data = pack(q)
  while (data.length > QR_MAX_PAYLOAD) {
    truncated = true
    if (q.b.length > 40) q.b = q.b.slice(0, Math.floor(q.b.length * 0.8)) + '…'
    else if (q.c && q.c.length > 1) q.c = q.c.slice(0, Math.floor(q.c.length * 0.8))
    else { q.b = q.b.slice(0, 40); q.t = q.t.slice(0, 80); data = pack(q); break }
    data = pack(q)
  }
  return { url: `${WEB_APP_URL}#/qr?d=${data}`, truncated }
}

export function decodeQrPayload(data: string): QrNote | null {
  try {
    const q = JSON.parse(strFromU8(inflateSync(base64UrlDecode(data)))) as QrNote
    if (typeof q !== 'object' || q == null || typeof q.t !== 'string' || typeof q.b !== 'string') return null
    if (q.c && !Array.isArray(q.c)) return null
    return q
  } catch { return null }
}

/** Nothing at all in the note: no text, list item, attachment, tag, reminder or place. Not kept on close. */
export function isAbsolutelyEmpty(n: Pick<Note, 'title' | 'body' | 'checklist' | 'attachments' | 'tagIds' | 'reminderTimeMillis' | 'locationName' | 'locationAddress' | 'locationLat' | 'locationLng'>): boolean {
  return !n.title.trim() && !n.body.trim() && n.checklist.every((c) => !c.text.trim()) && n.attachments.length === 0 &&
    n.tagIds.length === 0 && n.reminderTimeMillis == null && !n.locationName?.trim() && !n.locationAddress?.trim() && n.locationLat == null
}
