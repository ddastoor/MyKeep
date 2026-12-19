// Google Sheets export, the calendar agenda note and the morning briefing (read aloud), shared
// with Android (com.example.domain.SheetExport, AgendaNote, MorningBriefing).
import { sortedChecklist, type Note } from '../model'

// ---------------- Sheets export ----------------
export interface SheetRow { item: string; quantity: number | null; unit: string; price: number | null; done: boolean }

const UNITS = 'kg|g|gm|grams?|l|ltr|litres?|liters?|ml|pcs?|pieces?|packs?|pkts?|packets?|dozen|doz|boxes|box|bottles?|cans?|bags?|lbs?|oz|x'
const QTY_FRONT = new RegExp(`^(\\d+(?:[.,]\\d+)?)\\s*(${UNITS})?\\b\\s*(?:of\\s+)?(.+)$`, 'i')
const QTY_BACK = new RegExp(`^(.+?)\\s*[-–:,]?\\s*(?:x\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(${UNITS})?$`, 'i')
const PRICE = /(?:^|\s|[-–:,(@])\s*(?:(?:₹|rs\.?|inr|\$|€|£)\s*(\d+(?:[.,]\d{1,2})?)|(\d+(?:[.,]\d{1,2})?)\s*(?:₹|rs\.?|inr|\/-|\$|€|£))\)?\s*$/i

const num = (s: string) => Number(s.replace(',', '.'))

/** Splits "2 kg rice ₹120", "Milk x3 - $4.50" and "Bread" into item, quantity, unit and price. */
export function parseItem(text: string, done = false): SheetRow {
  let t = text.trim()
  let price: number | null = null
  const pm = PRICE.exec(t)
  if (pm) {
    price = num(pm[1] ?? pm[2])
    t = t.slice(0, pm.index).replace(/[\s\-–:,(@]+$/, '').trim()
  }
  let quantity: number | null = null
  let unit = ''
  let m = QTY_FRONT.exec(t)
  if (m && m[3].trim()) {
    quantity = num(m[1]); unit = (m[2] ?? '').toLowerCase() === 'x' ? '' : m[2] ?? ''; t = m[3].trim()
  } else if ((m = QTY_BACK.exec(t)) && /\D/.test(m[1])) {
    quantity = num(m[2]); unit = m[3] ?? ''; t = m[1].trim()
  }
  return { item: t, quantity, unit, price, done }
}

export function sheetRows(n: Note): SheetRow[] {
  if (n.noteType === 'CHECKLIST') return sortedChecklist(n).filter((c) => c.text.trim()).map((c) => parseItem(c.text, c.isChecked))
  return n.body.split('\n').map((l) => /^\s*(?:[-*+]\s+)?(?:\[([ xX])]\s+)?(.*)$/.exec(l)!).filter((m) => m[2].trim())
    .map((m) => parseItem(m[2], !!m[1] && m[1] !== ' '))
}

/** The table that goes into the Sheet: a header, a row per item and a total when there are prices. */
export function sheetTable(n: Note): (string | number)[][] {
  const rows = sheetRows(n)
  const out: (string | number)[][] = [['Item', 'Quantity', 'Unit', 'Price', 'Line total', 'Done']]
  rows.forEach((r, i) => {
    const line = i + 2
    out.push([r.item, r.quantity ?? '', r.unit, r.price ?? '', r.price != null ? `=IF(B${line}="",D${line},B${line}*D${line})` : '', r.done ? 'Yes' : 'No'])
  })
  if (rows.some((r) => r.price != null)) out.push(['Total', '', '', '', `=SUM(E2:E${rows.length + 1})`, ''])
  return out
}

export function toCsv(table: (string | number)[][]): string {
  return table.map((r) => r.map((v) => {
    const s = String(v)
    return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s
  }).join(',')).join('\r\n')
}

// ---------------- Calendar agenda note ----------------
export interface AgendaEvent { id: string; title: string; start: number; end: number; allDay: boolean; location?: string }

export function agendaKey(now = Date.now()): string {
  const d = new Date(now)
  const p = (x: number) => String(x).padStart(2, '0')
  return `agenda:${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

export function agendaTitle(now = Date.now()): string {
  return `Agenda · ${new Date(now).toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' })}`
}

const time = (ms: number) => new Date(ms).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' })

/** One heading per event with room for notes under it; all-day events first. */
export function agendaBody(events: AgendaEvent[]): string {
  if (!events.length) return 'No events today.\n\n## Notes\n'
  const sorted = [...events].sort((a, b) => (a.allDay === b.allDay ? a.start - b.start : a.allDay ? -1 : 1))
  return sorted.map((e) => {
    const when = e.allDay ? 'All day' : `${time(e.start)}–${time(e.end)}`
    return `## ${when} · ${e.title || '(No title)'}${e.location ? `\n_${e.location}_` : ''}\n- `
  }).join('\n\n') + '\n'
}

/**
 * Adds events that aren't in the note yet (matched by their heading), leaving what was written
 * under the existing ones alone.
 */
export function refreshAgendaBody(body: string, events: AgendaEvent[]): { body: string; added: number } {
  const missing = events.filter((e) => !body.includes(`· ${e.title || '(No title)'}`))
  if (!missing.length) return { body, added: 0 }
  const cleaned = body.replace(/^No events today\.\n*/, '')
  return { body: `${cleaned.trimEnd()}\n\n${agendaBody(missing)}`.trimStart(), added: missing.length }
}

// ---------------- Morning briefing ----------------
/** What "Good morning" reads out: today's reminders and today's daily checklist. */
export function morningBriefing(notes: Note[], now = Date.now()): string {
  const start = new Date(now); start.setHours(0, 0, 0, 0)
  const end = start.getTime() + 86_400_000
  const reminders = notes.filter((n) => !n.isTrashed && n.reminderTimeMillis != null && n.reminderTimeMillis >= start.getTime() && n.reminderTimeMillis < end)
    .sort((a, b) => a.reminderTimeMillis! - b.reminderTimeMillis!)
  const p = (x: number) => String(x).padStart(2, '0')
  const d = new Date(now)
  const daily = notes.find((n) => !n.isTrashed && n.sourceFingerprint === `daily:${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`)
  const open = daily ? sortedChecklist(daily).filter((c) => !c.isChecked && c.text.trim()) : []
  const parts = ['Good morning.']
  if (reminders.length) {
    parts.push(`You have ${reminders.length} reminder${reminders.length === 1 ? '' : 's'} today.`)
    for (const r of reminders) parts.push(`At ${time(r.reminderTimeMillis!)}, ${r.title.trim() || r.body.split('\n')[0].slice(0, 80) || 'a note'}.`)
  } else parts.push('No reminders today.')
  if (open.length) {
    parts.push(`On today's checklist: ${open.slice(0, 12).map((c) => c.text.trim()).join(', ')}.`)
    if (open.length > 12) parts.push(`And ${open.length - 12} more.`)
  } else if (daily) parts.push("Today's checklist is all done.")
  return parts.join(' ')
}
