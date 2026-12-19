// Port of SmartDateParser.kt: finds "tomorrow 6pm", "on friday at 3:30", "dec 24", "in 20 minutes".
export interface SmartDateMatch {
  triggerAtMillis: number
  phrase: string
  start: number
  end: number // inclusive
}

const DEFAULT_HOUR = 9
const WEEKDAYS: Record<string, number> = {
  sunday: 0, sun: 0, monday: 1, mon: 1, tuesday: 2, tue: 2, tues: 2, wednesday: 3, wed: 3,
  thursday: 4, thu: 4, thur: 4, thurs: 4, friday: 5, fri: 5, saturday: 6, sat: 6,
}
const MONTHS: Record<string, number> = {
  january: 0, jan: 0, february: 1, feb: 1, march: 2, mar: 2, april: 3, apr: 3, may: 4, june: 5, jun: 5,
  july: 6, jul: 6, august: 7, aug: 7, september: 8, sep: 8, sept: 8, october: 9, oct: 9,
  november: 10, nov: 10, december: 11, dec: 11,
}
const byLen = (o: Record<string, number>) => Object.keys(o).sort((a, b) => b.length - a.length).join('|')
const weekdayAlt = byLen(WEEKDAYS)
const monthAlt = byLen(MONTHS)

const relativeRe = /\bin\s+(an?|\d{1,3})\s+(min|mins|minute|minutes|hr|hrs|hour|hours|day|days|week|weeks)\b/i
const dayWordRe = new RegExp(
  `\\b(day after tomorrow|today|tonight|tomorrow|tmrw|tmr|next week|this weekend|(?:(?:on|next|this)\\s+)?(?:${weekdayAlt}))\\b`,
  'gi',
)
const monthDayRe = new RegExp(
  `\\b(?:on\\s+)?(?:(${monthAlt})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?|(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?(${monthAlt}))\\b`,
  'gi',
)
const timeRe = /\b(?:at\s+)?(?:(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)|(\d{1,2}):(\d{2})|(noon|midday|midnight))(?![\w:])/gi
const atHourRe = /\bat\s+(\d{1,2})\b(?![:\d])/gi
const partOfDayRe = /\b(?:in the\s+|this\s+)?(morning|afternoon|evening)\b/gi

interface Range { first: number; last: number }
interface DayHit { range: Range; apply: (d: Date) => void; impliedHour: number | null }
interface TimeHit { range: Range; hour: number; minute: number }

const rangeOf = (m: RegExpExecArray): Range => ({ first: m.index, last: m.index + m[0].length - 1 })
const setTime = (d: Date, h: number, m: number) => d.setHours(h, m, 0, 0)
const distance = (a: Range, b: Range) => (a.first > b.last ? a.first - b.last : b.first > a.last ? b.first - a.last : 0)

function moveToWeekday(d: Date, weekday: number, forceNextWeek: boolean) {
  const today = d.getDay()
  let delta: number
  if (forceNextWeek) {
    let toNextMonday = (1 - today + 7) % 7
    if (toNextMonday === 0) toNextMonday = 7
    delta = toNextMonday + ((weekday - 1 + 7) % 7)
  } else {
    delta = (weekday - today + 7) % 7
    if (delta === 0) delta = 7
  }
  d.setDate(d.getDate() + delta)
}

function daysInMonth(d: Date) {
  return new Date(d.getFullYear(), d.getMonth() + 1, 0).getDate()
}

function findDayHits(text: string): DayHit[] {
  const hits: DayHit[] = []
  for (const m of text.matchAll(dayWordRe)) {
    const r = rangeOf(m as RegExpExecArray)
    const word = m[0].toLowerCase().replace(/\s+/g, ' ')
    switch (word) {
      case 'today': hits.push({ range: r, apply: () => {}, impliedHour: null }); break
      case 'tonight': hits.push({ range: r, apply: () => {}, impliedHour: 20 }); break
      case 'tomorrow': case 'tmrw': case 'tmr': hits.push({ range: r, apply: (d) => d.setDate(d.getDate() + 1), impliedHour: null }); break
      case 'day after tomorrow': hits.push({ range: r, apply: (d) => d.setDate(d.getDate() + 2), impliedHour: null }); break
      case 'next week': hits.push({ range: r, apply: (d) => moveToWeekday(d, 1, true), impliedHour: null }); break
      case 'this weekend': hits.push({ range: r, apply: (d) => moveToWeekday(d, 6, false), impliedHour: 10 }); break
      default: {
        const parts = word.split(' ')
        const modifier = parts.length > 1 ? parts[0] : ''
        const last = parts[parts.length - 1]
        const wd = WEEKDAYS[last]
        if (wd === undefined) continue
        if (last.length <= 4 && modifier === '' && last !== 'tues' && last !== 'thur') continue
        hits.push({ range: r, apply: (d) => moveToWeekday(d, wd, modifier === 'next'), impliedHour: null })
      }
    }
  }
  for (const m of text.matchAll(monthDayRe)) {
    const monthWord = (m[1] ?? m[4])?.toLowerCase()
    const dayNum = parseInt(m[2] ?? m[3] ?? '', 10)
    if (!monthWord || isNaN(dayNum)) continue
    const month = MONTHS[monthWord]
    if (month === undefined || dayNum < 1 || dayNum > 31) continue
    hits.push({
      range: rangeOf(m as RegExpExecArray),
      apply: (d) => {
        const nowCopy = new Date(d)
        d.setDate(1)
        d.setMonth(month)
        d.setDate(Math.min(dayNum, daysInMonth(d)))
        setTime(d, 23, 59)
        if (d < nowCopy) d.setFullYear(d.getFullYear() + 1)
      },
      impliedHour: null,
    })
  }
  return hits
}

function findTimeHits(text: string): TimeHit[] {
  const hits: TimeHit[] = []
  for (const m of text.matchAll(timeRe)) {
    const r = rangeOf(m as RegExpExecArray)
    const named = m[6]?.toLowerCase()
    if (named) hits.push({ range: r, hour: named === 'midnight' ? 0 : 12, minute: 0 })
    else if (m[3]) {
      const h = parseInt(m[1], 10)
      const min = m[2] ? parseInt(m[2], 10) : 0
      if (h < 1 || h > 12 || min > 59) continue
      const pm = m[3].toLowerCase().startsWith('p')
      hits.push({ range: r, hour: pm && h !== 12 ? h + 12 : !pm && h === 12 ? 0 : h, minute: min })
    } else {
      const h = parseInt(m[4], 10)
      const min = parseInt(m[5], 10)
      if (h > 23 || min > 59) continue
      const hour = m[0].toLowerCase().startsWith('at') && h >= 1 && h <= 7 ? h + 12 : h
      hits.push({ range: r, hour, minute: min })
    }
  }
  for (const m of text.matchAll(atHourRe)) {
    if (hits.some((h) => h.range.first === m.index)) continue
    const h = parseInt(m[1], 10)
    if (h < 1 || h > 12) continue
    hits.push({ range: rangeOf(m as RegExpExecArray), hour: h <= 7 ? h + 12 : h, minute: 0 })
  }
  for (const m of text.matchAll(partOfDayRe)) {
    const w = m[1].toLowerCase()
    hits.push({ range: rangeOf(m as RegExpExecArray), hour: w === 'morning' ? 9 : w === 'afternoon' ? 14 : 18, minute: 0 })
  }
  return hits
}

export function parseSmartDate(text: string, nowMillis = Date.now()): SmartDateMatch | null {
  if (!text.trim()) return null
  const rel = relativeRe.exec(text)
  if (rel) {
    const a = rel[1].toLowerCase()
    const amount = a === 'a' || a === 'an' ? 1 : parseInt(a, 10)
    if (amount > 0) {
      const d = new Date(nowMillis)
      const unit = rel[2].toLowerCase()
      if (unit.startsWith('min')) d.setMinutes(d.getMinutes() + amount)
      else if (unit.startsWith('h')) d.setHours(d.getHours() + amount)
      else if (unit.startsWith('day')) { d.setDate(d.getDate() + amount); setTime(d, DEFAULT_HOUR, 0) }
      else { d.setDate(d.getDate() + 7 * amount); setTime(d, DEFAULT_HOUR, 0) }
      return { triggerAtMillis: d.getTime(), phrase: rel[0], start: rel.index, end: rel.index + rel[0].length - 1 }
    }
  }
  const dayHits = findDayHits(text)
  const timeHits = findTimeHits(text)
  const day = dayHits.reduce<DayHit | null>((b, h) => (!b || h.range.first < b.range.first ? h : b), null)
  let time: TimeHit | null = null
  if (day) {
    const best = timeHits.reduce<TimeHit | null>((b, h) => (!b || distance(h.range, day.range) < distance(b.range, day.range) ? h : b), null)
    time = best && distance(best.range, day.range) <= 24 ? best : null
  } else {
    time = timeHits.reduce<TimeHit | null>((b, h) => (!b || h.range.first < b.range.first ? h : b), null)
  }
  if (!day && !time) return null
  const d = new Date(nowMillis)
  day?.apply(d)
  setTime(d, time?.hour ?? day?.impliedHour ?? DEFAULT_HOUR, time?.minute ?? 0)
  if (!day && d.getTime() <= nowMillis) d.setDate(d.getDate() + 1)
  if (d.getTime() <= nowMillis) return null
  const start = Math.min(day?.range.first ?? Infinity, time?.range.first ?? Infinity)
  const end = Math.max(day?.range.last ?? -1, time?.range.last ?? -1)
  return { triggerAtMillis: d.getTime(), phrase: text.substring(start, end + 1), start, end }
}
