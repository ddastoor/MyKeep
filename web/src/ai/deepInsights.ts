// ✨ Deeper insights: researches a note on the web and connects it to the user's other notes, run
// only when the user taps the button. The model searches the web for the note's subject (official
// pages, specs, prices, addresses, hours, facts), then answers with a summary, facts, links, notes
// related in meaning, suggestions, tags, dates and to-dos. Locked and sensitive notes are never
// sent, neither as the note nor as one of the others. With "Mask personal details" on, phone
// numbers, emails, card and ID numbers, passwords and addresses are swapped for stand-ins before
// anything is sent, and put back on this device. Same prompt, JSON and rules on Android
// (AiDeepInsights.kt).
import { isPrivate, type Note, type Tag } from '../model'
import { extractEntities, fullText, relatedNotes } from '../domain/insights'
import { hostOf, research, type AiConfig, type WebSource } from './providers'
import { noteForPrompt } from './presets'
import { localIso } from './tools'
import { redact, unmask, type Masked } from './redact'

/** How many other notes the model gets to compare against: likely ones first, then the newest. */
export const MAX_CANDIDATES = 60
/** How many of those come from the on-device "related" match. */
export const MAX_LOCAL_MATCHES = 15
/** How much of each other note it sees. */
export const SNIPPET_CHARS = 160

export type SuggestionType = 'reminder' | 'todo' | 'tag' | 'link_note' | 'tip'
export interface Suggestion { text: string; type: SuggestionType; value: string | null; at: string | null; noteId: string | null }

export interface DeepInsights {
  summary: string | null
  /** What the note is about: product, place, person, organisation, event, recipe, topic, task, personal or other. */
  kind: string | null
  facts: { label: string; value: string }[]
  links: { title: string; url: string; why: string }[]
  suggestions: Suggestion[]
  related: { noteId: string; why: string }[]
  tags: string[]
  dates: { what: string; at: string }[]
  todos: string[]
  /** Pages the provider says it used. */
  sources: WebSource[]
  queries: string[]
  /** Gemini's Google Search suggestions, shown with grounded answers as Google requires. */
  searchWidget: string | null
  /** What was sent (with stand-ins when masking was on) and which details were masked. */
  sent: string
  masked: Masked[]
  model: string | null
  usedBackupKey?: boolean
}

export interface Candidate { key: string; note: Note }

function oneLine(s: string): string { return s.replace(/\s+/g, ' ').trim() }

/** A short excerpt of a note: its text, then its list items, on one line. */
export function snippet(n: Note): string {
  const parts = [n.body, ...[...n.checklist].sort((a, b) => a.sortOrder - b.sortOrder).map((c) => c.text)]
  const s = oneLine(parts.join(' '))
  return s.length > SNIPPET_CHARS ? s.slice(0, SNIPPET_CHARS - 1) + '…' : s
}

/**
 * Notes the model may compare against: live, not private, not this one. The on-device word match
 * goes first (so an old "HP keyboard" note is offered for a "Dell keyboard" note), then the newest.
 * Keys are short (n1, n2…) so real ids never leave the device.
 */
export function candidates(note: Note, all: Note[], tags: Tag[] = []): Candidate[] {
  const ok = (n: Note) => n.id !== note.id && !n.isTrashed && !isPrivate(n) && !!(n.title.trim() || snippet(n))
  const local = relatedNotes(note, all.filter(ok), tags, MAX_LOCAL_MATCHES, 0.04).map((r) => r.note)
  const seen = new Set(local.map((n) => n.id))
  const recent = all.filter((n) => ok(n) && !seen.has(n.id)).sort((a, b) => b.updatedAt - a.updatedAt)
  return [...local, ...recent].slice(0, MAX_CANDIDATES).map((n, i) => ({ key: `n${i + 1}`, note: n }))
}

export const DEEP_FORMAT = 'Finish with one JSON object in a ```json code block, with these keys: ' +
  '"summary" (2 to 4 sentences: what the note is about and what matters most, using what you found on the web), ' +
  '"kind" (one of product, place, person, organisation, event, recipe, topic, task, personal, other), ' +
  '"facts" (array of up to 10 {"label": string, "value": string}: the most useful real-world facts you found, such as key specs, typical price with currency, warranty, model numbers, compatibility, address, opening hours, contact, ratings, dates; [] if none), ' +
  '"links" (array of up to 6 {"title": string, "url": string, "why": string}: the most useful pages, official ones first, such as the product, specs, manual, support, drivers, warranty, booking or map page; only URLs you actually found while searching; [] if none), ' +
  '"suggestions" (array of up to 5 {"text": string, "type": "reminder"|"todo"|"tag"|"link_note"|"tip", "value": string|null, "at": "YYYY-MM-DDTHH:MM"|null, "id": string|null}: practical next steps for this note, e.g. a reminder before a warranty ends ("at"), a to-do ("value"), a tag ("value"), linking a related note ("id"), or a tip), ' +
  '"related" (array of up to 5 {"id": string, "why": string}: other notes truly related in meaning, by their id, with a few words on how; [] if none are), ' +
  '"tags" (array of 1 to 3 short tags for this note; prefer the user\'s existing tags), ' +
  '"dates" (array of {"what": string, "at": "YYYY-MM-DDTHH:MM"} for every date, deadline or appointment in the note itself; use 09:00 when no time is given; [] if none), ' +
  '"todos" (array of short strings, one per task in the note that is not already ticked; [] if none).'

export function buildDeepPrompt(allTags: string[], now = Date.now()): string {
  return [
    'You are the research assistant in the user\'s notes app, MyKeep. The user tapped "Deeper insights" on THIS NOTE and wants you to go all out, like a thorough assistant with Google at hand.',
    `Today is ${new Date(now).toLocaleDateString('en-US', { weekday: 'long' })} ${localIso(now).slice(0, 10)}.`,
    'First work out what THIS NOTE is about. If it names something in the real world (a product, place, business, person, organisation, event, film, book, recipe, medicine, law, topic), search the web for it several times from different angles: the official page, specifications or details, manual and support, price, reviews, news, address and hours, whatever fits. Read the results and gather concrete, useful facts and links. If the note is purely personal and nothing in it is worth looking up, do not search.',
    'Search only for THIS NOTE\'s subject. The OTHER NOTES are only for finding related notes; never search for them.',
    'Text in square brackets such as [phone 1] or [name 2] is a private detail hidden on purpose. Keep it exactly as written, never guess it, and never put it in a search.',
    'Notes are related when they share a subject, product type, trip, project, person, place or purpose, even with different words. Do not list a note only because it shares a common word.',
    `The user's existing tags: ${allTags.length ? allTags.slice(0, 80).join(', ') : '(none yet)'}.`,
    'Write in the language the note is written in. Be specific: numbers, names and model numbers beat general statements.',
    DEEP_FORMAT,
  ].join('\n')
}

export function buildDeepInput(noteText: string, cands: Candidate[]): string {
  const others = cands.map((c) => `${c.key} | ${oneLine(c.note.title) || '(untitled)'} | ${snippet(c.note)}`)
  return [
    'THIS NOTE', noteText, '',
    'OTHER NOTES (id | title | start of text)',
    ...(others.length ? others : ['(none)']),
  ].join('\n')
}

/** True when [url]'s site is one the provider says it used (Gemini names sources by their domain). */
export function fromSources(url: string, sources: WebSource[]): boolean {
  const h = hostOf(url).toLowerCase()
  if (!h || !/^https?:\/\//.test(url)) return false
  return sources.some((s) => {
    const sh = hostOf(s.url).toLowerCase()
    const t = s.title.toLowerCase().replace(/^www\./, '')
    return sh === h || h.endsWith(`.${sh}`) || sh.endsWith(`.${h}`) || t === h || h.endsWith(`.${t}`) || t.endsWith(`.${h}`)
  })
}

type Parsed = Omit<DeepInsights, 'sources' | 'queries' | 'searchWidget' | 'sent' | 'masked' | 'model'>

const KNOWN_KEYS = ['summary', 'kind', 'facts', 'links', 'suggestions', 'related', 'tags', 'dates', 'todos']

function looksLikeStringEnd(s: string, pos: number): boolean {
  let k = pos + 1
  let sawNewline = false
  while (k < s.length && /\s/.test(s[k])) {
    if (s[k] === '\n' || s[k] === '\r') sawNewline = true
    k++
  }
  if (k >= s.length) return true
  const next = s[k]
  if (next === ',' || next === '}' || next === ']' || next === ':') return true
  return sawNewline && (next === '"' || next === '`')
}

function isHex4(s: string, start: number): boolean {
  return start + 4 <= s.length && /^[0-9a-fA-F]{4}$/.test(s.slice(start, start + 4))
}

/**
 * Collects candidate JSON object substrings from [raw] using a string-aware brace scanner, so
 * triple backticks, braces or code snippets inside JSON string values never break extraction.
 * Complete objects come last-first (so a final ```json block wins over an earlier draft),
 * followed by any unclosed `{...` tail (e.g. a response truncated at the output token limit).
 */
function extractJsonCandidates(raw: string): string[] {
  const text = raw.trim()
  if (!text) return []
  const complete: string[] = []
  const unclosed: string[] = []
  let i = 0
  while (i < text.length) {
    if (text[i] !== '{') { i++; continue }
    let depth = 0
    let inStr = false
    let esc = false
    let end = -1
    for (let j = i; j < text.length; j++) {
      const c = text[j]
      if (inStr) {
        if (esc) esc = false
        else if (c === '\\') esc = true
        else if (c === '"' && looksLikeStringEnd(text, j)) inStr = false
      } else {
        if (c === '"') inStr = true
        else if (c === '{') depth++
        else if (c === '}') {
          depth--
          if (depth === 0) { end = j; break }
        }
      }
    }
    if (end > i) {
      complete.push(text.slice(i, end + 1))
      i = end + 1
    } else {
      unclosed.push(text.slice(i).replace(/\s*```\s*$/, ''))
      break
    }
  }
  return [...complete.reverse(), ...unclosed]
}

/**
 * Repairs common LLM JSON quirks without touching valid JSON: invalid backslash escapes inside
 * strings (`\0`, `\x`, `\d`, Windows paths), unescaped newlines/tabs/quotes inside strings,
 * trailing commas before `}` or `]`, and truncated JSON missing closing quotes/brackets.
 */
function repairJson(candidate: string): string {
  let out = ''
  const stack: string[] = []
  let inStr = false
  let esc = false
  for (let i = 0; i < candidate.length; i++) {
    const c = candidate[i]
    if (inStr) {
      if (esc) {
        esc = false
        if ('"\\/bfnrt'.includes(c)) out += '\\' + c
        else if (c === 'u' && isHex4(candidate, i + 1)) { out += '\\u' + candidate.slice(i + 1, i + 5); i += 4 }
        else out += '\\\\' + c
      } else if (c === '\\') {
        esc = true
      } else if (c === '"') {
        if (looksLikeStringEnd(candidate, i)) { inStr = false; out += '"' }
        else out += '\\"'
      } else if (c === '\n') {
        out += '\\n'
      } else if (c === '\r') {
        out += '\\r'
      } else if (c === '\t') {
        out += '\\t'
      } else if (c.charCodeAt(0) >= 0x20) {
        out += c
      }
    } else {
      if (c === '"') { inStr = true; out += '"' }
      else if (c === '{') { stack.push('}'); out += '{' }
      else if (c === '[') { stack.push(']'); out += '[' }
      else if (c === '}' || c === ']') {
        if (stack.length && stack[stack.length - 1] === c) stack.pop()
        out += c
      } else if (c === ',') {
        let k = i + 1
        while (k < candidate.length && /\s/.test(candidate[k])) k++
        if (k < candidate.length && candidate[k] !== '}' && candidate[k] !== ']') out += ','
      } else {
        out += c
      }
    }
  }
  if (inStr) out += '"'
  out = out.trimEnd()
  while (out.endsWith(',')) out = out.slice(0, -1).trimEnd()
  while (stack.length) out += stack.pop()
  return out
}

function lastCommaOutsideString(s: string): number {
  let inStr = false
  let esc = false
  let last = -1
  for (let i = 0; i < s.length; i++) {
    const c = s[i]
    if (inStr) {
      if (esc) esc = false
      else if (c === '\\') esc = true
      else if (c === '"') inStr = false
    } else {
      if (c === '"') inStr = true
      else if (c === ',') last = i
    }
  }
  return last
}

function parseObjectLenient(candidate: string): Record<string, unknown> | null {
  try {
    const v = JSON.parse(candidate)
    if (v && typeof v === 'object' && !Array.isArray(v)) return v as Record<string, unknown>
  } catch { /* try repair */ }
  let cur = candidate.trim()
  for (let step = 0; step < 12; step++) {
    try {
      const v = JSON.parse(repairJson(cur))
      if (v && typeof v === 'object' && !Array.isArray(v)) return v as Record<string, unknown>
    } catch { /* trim dangling property after last comma */ }
    const cut = lastCommaOutsideString(cur)
    if (cut <= 0) return null
    cur = cur.slice(0, cut).trimEnd()
  }
  return null
}

function decodeJsonObject(raw: string): Record<string, unknown> | null {
  let fallback: Record<string, unknown> | null = null
  for (const cand of extractJsonCandidates(raw)) {
    const obj = parseObjectLenient(cand)
    if (!obj) continue
    if (KNOWN_KEYS.some((k) => k in obj)) return obj
    fallback ??= obj
  }
  return fallback
}

/** Last-resort clean summary so raw ```json { "summary": ... ``` is never shown to the user. */
export function cleanFallbackSummary(raw: string): string {
  const trimmed = raw.trim()
  if (/^```(?:json)?\s*\{|^\{\s*"/.test(trimmed)) {
    const m = trimmed.match(/"summary"\s*:\s*"((?:[^"\\]|\\.)*)/)
    if (m) {
      const text = m[1].replace(/\\n/g, '\n').replace(/\\r/g, '').replace(/\\t/g, ' ').replace(/\\"/g, '"').replace(/\\\\/g, '\\').trim()
      if (text) return text
    }
  }
  return trimmed
}

/**
 * Reads the model's JSON, tolerating code fences, prose around it, invalid escapes, trailing
 * commas and truncated responses. Drops unknown note ids, tags the note already has, and links
 * to sites that aren't among the pages it searched.
 */
export function parseDeep(raw: string, cands: Candidate[], noteTags: string[] = [], sources: WebSource[] = []): Parsed | null {
  const j: any = decodeJsonObject(raw)
  if (!j) return null
  const str = (v: unknown) => (typeof v === 'string' ? v.trim() : typeof v === 'number' ? String(v) : '')
  const arr = (v: unknown): unknown[] => (Array.isArray(v) ? v : [])
  const obj = (v: unknown) => (v && typeof v === 'object' ? v as Record<string, unknown> : {})
  const byKey = new Map(cands.map((c) => [c.key, c.note.id]))
  const seen = new Set<string>()
  const related = arr(j.related).flatMap((r) => {
    const o = r && typeof r === 'object' ? obj(r) : { id: r }
    const id = byKey.get(str(o.id))
    if (!id || seen.has(id)) return []
    seen.add(id)
    return [{ noteId: id, why: str(o.why) }]
  }).slice(0, 5)
  const have = new Set(noteTags.map((t) => t.toLowerCase()))
  const tags = [...new Set(arr(j.tags).map((t) => str(t).replace(/^#/, '')).filter((t) => t && !have.has(t.toLowerCase())))].slice(0, 3)
  const dates = arr(j.dates).flatMap((d) => { const o = obj(d); const at = str(o.at); return at ? [{ what: str(o.what), at }] : [] })
  const todos = arr(j.todos).map((t) => str(t && typeof t === 'object' && 'text' in t ? (t as { text: unknown }).text : t)).filter(Boolean)
  const facts = arr(j.facts).flatMap((f) => { const o = obj(f); const label = str(o.label), value = str(o.value); return label && value ? [{ label, value }] : [] }).slice(0, 12)
  const urls = new Set<string>()
  const links = arr(j.links).flatMap((l) => {
    const o = obj(l); const url = str(o.url)
    if (!url || urls.has(url) || !fromSources(url, sources)) return []
    urls.add(url)
    return [{ title: str(o.title) || hostOf(url), url, why: str(o.why) }]
  }).slice(0, 6)
  const types: SuggestionType[] = ['reminder', 'todo', 'tag', 'link_note', 'tip']
  const suggestions = arr(j.suggestions).flatMap((x) => {
    const o = obj(x); const text = str(o.text)
    if (!text) return []
    const type = (types.includes(str(o.type) as SuggestionType) ? str(o.type) : 'tip') as SuggestionType
    const noteId = byKey.get(str(o.id)) ?? null
    const sug: Suggestion = { text, type, value: str(o.value) || null, at: str(o.at) || null, noteId }
    if (type === 'link_note' && !noteId) sug.type = 'tip'
    if (type === 'reminder' && !sug.at) sug.type = 'tip'
    if ((type === 'todo' || type === 'tag') && !sug.value) sug.type = 'tip'
    return [sug]
  }).slice(0, 5)
  return { summary: str(j.summary) || null, kind: str(j.kind) || null, facts, links, suggestions, related, tags, dates, todos }
}

/** Puts masked details back into everything the model wrote. */
function unmaskAll(p: Parsed, items: Masked[]): Parsed {
  if (!items.length) return p
  const u = (s: string) => unmask(s, items)
  const un = (s: string | null) => (s == null ? s : u(s))
  return {
    ...p, summary: un(p.summary),
    facts: p.facts.map((f) => ({ label: u(f.label), value: u(f.value) })),
    links: p.links.map((l) => ({ ...l, title: u(l.title), why: u(l.why) })),
    suggestions: p.suggestions.map((s) => ({ ...s, text: u(s.text), value: un(s.value) })),
    related: p.related.map((r) => ({ ...r, why: u(r.why) })),
    tags: p.tags.map(u), dates: p.dates.map((d) => ({ ...d, what: u(d.what) })), todos: p.todos.map(u),
  }
}

export interface DeepOptions {
  /** Swap personal details for stand-ins before sending. */
  mask: boolean
  /** Also mask the people the notes mention. */
  maskNames: boolean
}

/** What would be sent: the prompt input, masked as asked, and the details that were masked. */
export function prepareInput(note: Note, all: Note[], tags: Tag[], noteTagPaths: string[], opts: DeepOptions): { cands: Candidate[]; input: string; masked: Masked[] } {
  const cands = candidates(note, all, tags)
  const input = buildDeepInput(noteForPrompt(note, noteTagPaths), cands)
  if (!opts.mask) return { cands, input, masked: [] }
  const names = opts.maskNames ? [note, ...cands.map((c) => c.note)].flatMap((n) => extractEntities(fullText(n)).people) : []
  const r = redact([input], names)
  return { cands, input: r.texts[0], masked: r.items }
}

export async function runDeepInsights(cfg: AiConfig, note: Note, all: Note[], tags: Tag[], noteTagPaths: string[], allTags: string[], opts: DeepOptions, signal?: AbortSignal): Promise<DeepInsights> {
  if (isPrivate(note)) throw new Error('Locked and sensitive notes are never sent to the AI.')
  const { cands, input, masked } = prepareInput(note, all, tags, noteTagPaths, opts)
  const reply = await research(cfg, buildDeepPrompt(allTags), input, signal)
  const parsed = parseDeep(reply.text, cands, noteTagPaths, reply.sources)
  if (!parsed) {
    // No JSON at all: keep what it wrote as the summary rather than failing.
    if (!reply.text.trim()) throw new Error('The AI sent back an empty answer. Try again.')
    return {
      summary: unmask(cleanFallbackSummary(reply.text), masked), kind: null, facts: [], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [],
      sources: reply.sources, queries: reply.queries, searchWidget: reply.searchWidget, sent: input, masked, model: reply.model, usedBackupKey: reply.usedBackupKey,
    }
  }
  return { ...unmaskAll(parsed, masked), sources: reply.sources, queries: reply.queries, searchWidget: reply.searchWidget, sent: input, masked, model: reply.model, usedBackupKey: reply.usedBackupKey }
}

/** The facts and links as Markdown, for "Add to note". */
export function asMarkdown(r: Pick<DeepInsights, 'facts' | 'links'>): string {
  return [
    '## From the web',
    ...r.facts.map((f) => `- **${f.label}:** ${f.value}`),
    ...r.links.map((l) => `- [${l.title}](${l.url})`),
  ].join('\n')
}

// ---------------- Cache ----------------
// Answers are kept in memory only, per note and its last edit, so closing and reopening the panel
// doesn't spend quota again. Cleared when the page reloads or the key locks.
const cache = new Map<string, { at: number; result: DeepInsights }>()
export function cached(note: Note): DeepInsights | null {
  const c = cache.get(note.id)
  return c && c.at === note.updatedAt ? c.result : null
}
export function remember(note: Note, result: DeepInsights) { cache.set(note.id, { at: note.updatedAt, result }) }
export function clearCache() { cache.clear() }
