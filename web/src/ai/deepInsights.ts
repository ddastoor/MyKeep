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
import { linkedTitleKeys, normalizeTitle } from '../domain/notes'
import { getGoogleImagesKey, searchWebImages, type ImageSearchEngine, type WebImageResult } from '../domain/webImages'
import { callModel, hostOf, research, type AiConfig, type WebSource } from './providers'
import { noteForPrompt } from './presets'
import { localIso, parseLocalTime } from './tools'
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
  /** 2–3 short follow-up questions the user can tap next to dig deeper or act on these insights. */
  followUps?: string[]
  /** Optional web image queries proposed when "Include web images" is enabled. */
  imageQueries?: string[]
  /** Optional candidate web images fetched via WebImageSearch when "Include web images" is enabled. */
  suggestedImages?: WebImageResult[]
  /** True when the model produced actionable items but all were filtered as already suggested or already in the note. */
  allFilteredAsSeen?: boolean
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
  '"summary" (2 to 4 sentences: what matters most from what you found on the web — never repeat information already written verbatim in the note), ' +
  '"kind" (one of product, place, person, organisation, event, recipe, topic, task, personal, other), ' +
  '"facts" (array of up to 10 {"label": string, "value": string}: the most useful NEW real-world facts NOT already written in THIS NOTE, such as missing specs, typical price with currency, warranty, model numbers, compatibility, address, opening hours, contact, ratings, dates; [] if none), ' +
  '"links" (array of up to 6 {"title": string, "url": string, "why": string}: the most useful NEW pages NOT already in THIS NOTE, official ones first, such as the product, specs, manual, support, drivers, warranty, booking or map page; only URLs you actually found while searching; [] if none), ' +
  '"suggestions" (array of up to 5 {"text": string, "type": "reminder"|"todo"|"tag"|"link_note"|"tip", "value": string|null, "at": "YYYY-MM-DDTHH:MM"|null, "id": string|null}: practical NEW next steps NOT already in THIS NOTE, e.g. a reminder before a warranty ends ("at"), a new to-do ("value"), a new tag ("value"), linking an unlinked related note ("id"), or a fresh tip), ' +
  '"related" (array of up to 5 {"id": string, "why": string}: other notes truly related in meaning that are NOT already [[linked]] in THIS NOTE, by their id, with a few words on how; [] if none are), ' +
  '"tags" (array of 1 to 3 short tags NOT already on THIS NOTE; prefer the user\'s existing tags), ' +
  '"dates" (array of {"what": string, "at": "YYYY-MM-DDTHH:MM"} for dates/deadlines in THIS NOTE only when no matching reminder is already set, plus useful external dates found on the web such as warranty expiry or renewals; use 09:00 when no time is given; [] if none), ' +
  '"todos" (array of short strings for helpful NEW next-step tasks NOT already written in THIS NOTE or its checklist; [] if none), ' +
  '"follow_ups" (array of 2 to 3 short, specific follow-up questions the user might ask next to dig deeper, compare options, or add more detail to this note; [] if none).'

const IMAGE_QUERIES_FORMAT =
  ' Also include "image_queries" (array of 2 to 3 short, concrete web image search phrases for useful reference photos, diagrams or product images for this note — only when visuals genuinely help; [] for purely personal notes or if none).'

const FRESH_ANGLES = [
  'alternatives, competing options, pricing/value comparisons, and common pitfalls or buyer mistakes',
  'maintenance, longevity, care tips, accessories, compatibility, and insider tips',
  'local/regional nuances, hidden fees or rules, history/background context, and expert workflows',
  'long-term ownership, upgrades, troubleshooting edge cases, and deeper reference guides',
]

export interface DeepSeenHistory {
  noteId: string
  updatedAt: number
  rounds?: number
  summaries?: string[]
  facts: string[]
  links: string[]
  suggestions: string[]
  related: string[]
  tags: string[]
  dates: string[]
  todos: string[]
  followUps: string[]
  imageUrls: string[]
  imageStems?: string[]
  imageTitles?: string[]
  imageQueries: string[]
}

export function emptySeenHistory(noteId = ''): DeepSeenHistory {
  return {
    noteId, updatedAt: 0, rounds: 0, summaries: [],
    facts: [], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [], followUps: [],
    imageUrls: [], imageStems: [], imageTitles: [], imageQueries: [],
  }
}

export function isSeenHistoryEmpty(h: DeepSeenHistory | null | undefined): boolean {
  if (!h) return true
  return !(h.summaries?.length) && !h.facts.length && !h.links.length && !h.suggestions.length && !h.related.length &&
    !h.tags.length && !h.dates.length && !h.todos.length && !h.followUps.length &&
    !h.imageUrls.length && !(h.imageStems?.length) && !(h.imageTitles?.length) && !h.imageQueries.length
}

export function buildExclusionSection(seen?: DeepSeenHistory | null): string[] {
  if (!seen || isSeenHistoryEmpty(seen)) return []
  const lines = ['PREVIOUSLY SUGGESTED FOR THIS NOTE — DO NOT REPEAT OR PARAPHRASE (suggest only brand-new items):']
  if (seen.summaries?.length) lines.push(`Angles already covered: ${seen.summaries.slice(-6).join(' | ').slice(0, 480)}`)
  if (seen.facts.length) lines.push(`Facts already suggested: ${seen.facts.slice(-18).join('; ').slice(0, 600)}`)
  if (seen.links.length) lines.push(`Links already suggested: ${seen.links.slice(-12).join('; ').slice(0, 400)}`)
  if (seen.suggestions.length) lines.push(`Suggestions already given: ${seen.suggestions.slice(-12).join('; ').slice(0, 460)}`)
  if (seen.tags.length) lines.push(`Tags already suggested: ${seen.tags.slice(-12).join(', ').slice(0, 200)}`)
  if (seen.todos.length) lines.push(`To-dos already suggested: ${seen.todos.slice(-12).join('; ').slice(0, 360)}`)
  if (seen.dates.length) lines.push(`Dates already suggested: ${seen.dates.slice(-8).join('; ').slice(0, 260)}`)
  if (seen.followUps.length) lines.push(`Follow-ups already suggested: ${seen.followUps.slice(-10).join('; ').slice(0, 360)}`)
  if (seen.imageTitles?.length) lines.push(`Images already shown: ${seen.imageTitles.slice(-14).join('; ').slice(0, 320)}`)
  if (seen.imageQueries.length) lines.push(`Image searches already used: ${seen.imageQueries.slice(-8).join('; ').slice(0, 260)}`)
  return lines
}

export function buildDeepPrompt(
  allTags: string[],
  now = Date.now(),
  includeImages = false,
  isMorePass = false,
  round = 0,
  retryForNovelty = false,
): string {
  const angleHint = FRESH_ANGLES[Math.max(0, round) % FRESH_ANGLES.length]
  const lines = [
    'You are the research assistant in the user\'s notes app, MyKeep. The user tapped "Deeper insights" on THIS NOTE and wants you to go all out, like a thorough assistant with Google at hand.',
    `Today is ${new Date(now).toLocaleDateString('en-US', { weekday: 'long' })} ${localIso(now).slice(0, 10)}.`,
    'STRICT NO-DUPLICATION RULE: Read THIS NOTE carefully (title, text, checklist, attachments, tags, and any reminder already set). NEVER suggest or repeat any fact, figure, price, address, phone number, email, code, URL, tag, task, tip, or already-linked note that is already written in THIS NOTE. Only surface MISSING, genuinely NEW information and fresh next steps.',
    'First work out what THIS NOTE is about. If it names something in the real world (a product, place, business, person, organisation, event, film, book, recipe, medicine, law, topic), search the web for it several times from different angles: the official page, specifications or details, manual and support, price, reviews, news, address and hours, whatever fits. Read the results and gather concrete, useful facts and links. If the note is purely personal and nothing in it is worth looking up, do not search.',
    'Search only for THIS NOTE\'s subject. The OTHER NOTES are only for finding related notes; never search for them.',
    'Text in square brackets such as [phone 1] or [name 2] is a private detail hidden on purpose. Keep it exactly as written, never guess it, and never put it in a search.',
    'Notes are related when they share a subject, product type, trip, project, person, place or purpose, even with different words. Do not list a note only because it shares a common word.',
    `The user's existing tags: ${allTags.length ? allTags.slice(0, 80).join(', ') : '(none yet)'}.`,
    'Write in the language the note is written in. Be specific: numbers, names and model numbers beat general statements.',
    'If a PREVIOUSLY SUGGESTED section is included below, NEVER repeat or paraphrase any fact, link, suggestion, tag, date, to-do, follow-up, image title, or image query listed there — only surface genuinely new, distinct information and next steps.',
  ]
  if (isMorePass) {
    lines.push(`FRESH-ANGLE DISCOVERY PASS (Round ${round + 1}): The user already saw earlier insights and asked for MORE NEW INSIGHTS. Pivot away from what was already covered and explore untouched angles — especially ${angleHint}. Your "summary" MUST cover ONLY the new angle and newly discovered insights from THIS round (never re-summarize what the note is about or repeat Round 1).`)
    if (includeImages) {
      lines.push('For "image_queries", propose 2 to 3 DIFFERENT, concrete visual angles that were NOT already searched (for example: diagrams, close-ups, competing alternatives, accessories, usage scenes, or location/map views).')
    }
  }
  if (retryForNovelty) {
    lines.push('CRITICAL RETRY: Your previous reply only repeated items already in THIS NOTE or previously suggested. Discard every repeated point completely, run fresh web searches from a totally different angle, and return strictly brand-new facts, links, suggestions, to-dos, and image queries.')
  }
  lines.push(DEEP_FORMAT + (includeImages ? IMAGE_QUERIES_FORMAT : ''))
  return lines.join('\n')
}

export function buildDeepInput(noteText: string, cands: Candidate[], seen?: DeepSeenHistory | null): string {
  const others = cands.map((c) => `${c.key} | ${oneLine(c.note.title) || '(untitled)'} | ${snippet(c.note)}`)
  const excl = buildExclusionSection(seen)
  return [
    'THIS NOTE', noteText, '',
    ...(excl.length ? [...excl, ''] : []),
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

const KNOWN_KEYS = ['summary', 'kind', 'facts', 'links', 'suggestions', 'related', 'tags', 'dates', 'todos', 'follow_ups', 'image_queries']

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
  const followUps = [...new Set(arr(j.follow_ups).map((q) => str(q)).filter(Boolean))].slice(0, 3)
  const imageQueries = [...new Set(arr(j.image_queries).map((q) => str(q)).filter(Boolean))].slice(0, 3)
  return { summary: str(j.summary) || null, kind: str(j.kind) || null, facts, links, suggestions, related, tags, dates, todos, followUps, imageQueries }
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
    followUps: (p.followUps ?? []).map(u),
    imageQueries: (p.imageQueries ?? []).map(u),
  }
}

export interface DeepOptions {
  /** Swap personal details for stand-ins before sending. */
  mask: boolean
  /** Also mask the people the notes mention. */
  maskNames: boolean
  /** Use live web search grounding when answering follow-ups (default true). */
  webSearch?: boolean
  /** Also fetch up to 6 relevant web images using WebImageSearch (default false). */
  includeImages?: boolean
  /** Optional explicit seen history; defaults to the device's persisted history for this note. */
  seen?: DeepSeenHistory | null
}

const INCLUDE_IMAGES_KEY = 'mykeep_deep_include_images'

export function getIncludeWebImages(): boolean {
  try {
    return typeof localStorage !== 'undefined' && localStorage.getItem(INCLUDE_IMAGES_KEY) === '1'
  } catch {
    return false
  }
}

export function setIncludeWebImages(on: boolean) {
  try {
    if (typeof localStorage !== 'undefined') localStorage.setItem(INCLUDE_IMAGES_KEY, on ? '1' : '0')
  } catch { /* ignore */ }
}

// ---------------- Normalization, Semantic Deduplication & Paginated Web Images ----------------
const STRIP_EDGE_PUNCT = /^[\p{P}\s•–—]+|[\p{P}\s•–—]+$/gu
const BODY_URL_RE = /https?:\/\/[^\s<>()[\]"']+/gi
const EMAIL_RE = /[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}/g
const PHONE_RE = /(?<!\d)(?:\+?\d[\d\s().-]{8,16}\d)(?!\d)/g
const CODE_RE = /\b(?=[A-Za-z0-9-]*[A-Za-z])(?=[A-Za-z0-9-]*\d{2,})[A-Za-z0-9][A-Za-z0-9-]{3,}\b/g
const NUMBER_RE = /\b\d+(?:[.,]\d+)?\b/g
const TASK_LINE_RE = /^\s*(?:[-*•+]|\d+[.)]|\[[ xX]\]|[☐☑✓]|todo\s*:)\s+/i
const WORD_RE = /[\p{L}\p{N}]+/gu
const TRACKING_PARAMS = new Set(['utm_source', 'utm_medium', 'utm_campaign', 'utm_term', 'utm_content', 'fbclid', 'gclid', 'ref'])
const STOP_WORDS = new Set([
  'a', 'an', 'the', 'is', 'are', 'was', 'were', 'be', 'been', 'being', 'to', 'of', 'in', 'on', 'at',
  'for', 'with', 'by', 'from', 'as', 'it', 'its', 'this', 'that', 'these', 'those', 'and', 'or', 'but',
  'if', 'so', 'do', 'does', 'did', 'has', 'have', 'had', 'your', 'my', 'you', 'we', 'they', 'their',
  'our', 'can', 'could', 'will', 'would', 'should', 'may', 'might', 'into', 'about', 'up', 'out', 'no',
  'not', 'via', 'per', 'than', 'also', 'very', 'just', 'more', 'most', 'all', 'any', 'some', 'such',
  'only', 'still', 'yet', 'here', 'there', 'when', 'where', 'how', 'what', 'who', 'why', 'which',
])
const GENERIC_IMAGE_STEMS = new Set(['thumb', 'thumbnail', 'image', 'photo', 'picture', 'index', 'default', 'original', 'file', 'media'])
const GENERIC_IMAGE_TITLES = new Set(['web image', 'suggested web image', 'image', 'photo', 'picture', 'untitled'])
const REMINDER_DEDUP_WINDOW_MS = 15 * 60 * 1000
const MAX_IMAGE_PAGES = 3

export function normalizeSeenKey(raw: string): string {
  return raw.replace(/\s+/g, ' ').trim().replace(STRIP_EDGE_PUNCT, '').toLowerCase()
}

export function stripMarkdown(raw: string): string {
  return raw
    .replace(/\[([^\]]+)\]\((https?:\/\/[^)]+)\)/g, '$1')
    .replace(/\[\[([^\]]+)\]\]/g, '$1')
    .replace(/^\s*#{1,6}\s+/gm, '')
    .replace(/^\s*[-*+]\s+\[[ xX]\]\s*/gm, '')
    .replace(/^\s*(?:[-*+•]|\d+[.)])\s+/gm, '')
    .replace(/[*_`~]+/g, '')
    .replace(/\s+/g, ' ')
    .trim()
}

export function contentTokens(raw: string): Set<string> {
  const out = new Set<string>()
  for (const m of stripMarkdown(raw).toLowerCase().matchAll(WORD_RE)) {
    const w = m[0]
    if (w.length >= 2 && !STOP_WORDS.has(w)) out.add(w)
  }
  return out
}

function extractPhonesAndEmails(raw: string): Set<string> {
  const out = new Set<string>()
  for (const m of raw.matchAll(EMAIL_RE)) out.add(`e:${m[0].toLowerCase()}`)
  for (const m of raw.matchAll(PHONE_RE)) {
    const digits = m[0].replace(/\D/g, '')
    if (digits.length >= 10) out.add(`p:${digits.slice(-10)}`)
    else if (digits.length >= 8) out.add(`p:${digits}`)
  }
  return out
}

function extractCodes(raw: string): Set<string> {
  const out = new Set<string>()
  for (const m of raw.matchAll(CODE_RE)) {
    const c = m[0].toLowerCase().replace(/-/g, '')
    if (c.length >= 5) out.add(c)
  }
  return out
}

function extractNumbers(raw: string): Set<string> {
  const out = new Set<string>()
  for (const m of raw.matchAll(NUMBER_RE)) out.add(m[0].replace(/,/g, ''))
  return out
}

interface TextSeg {
  norm: string
  tokens: Set<string>
  contacts: Set<string>
  codes: Set<string>
  numbers: Set<string>
}

function toSeg(raw: string): TextSeg {
  const clean = stripMarkdown(raw)
  return {
    norm: normalizeSeenKey(clean),
    tokens: contentTokens(clean),
    contacts: extractPhonesAndEmails(raw),
    codes: extractCodes(raw),
    numbers: extractNumbers(clean),
  }
}

function splitSegments(raw: string): TextSeg[] {
  if (!raw.trim()) return []
  const out: TextSeg[] = []
  for (const line of raw.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed) continue
    const seg = toSeg(trimmed)
    if (seg.norm) out.push(seg)
    const sentences = trimmed.split(/(?<=[.!?])\s+/)
    if (sentences.length > 1) {
      for (const s of sentences) {
        const sSeg = toSeg(s)
        if (sSeg.norm && sSeg.norm !== seg.norm) out.push(sSeg)
      }
    }
  }
  return out
}

function containsWholePhrase(haystack: string, needle: string): boolean {
  if (!needle || haystack.length < needle.length) return false
  let from = 0
  while (true) {
    const idx = haystack.indexOf(needle, from)
    if (idx < 0) return false
    const startOk = idx === 0 || haystack[idx - 1] === ' '
    const end = idx + needle.length
    const endOk = end === haystack.length || haystack[end] === ' '
    if (startOk && endOk) return true
    from = idx + 1
  }
}

function setsEqual(a: Set<string>, b: Set<string>): boolean {
  if (a.size !== b.size) return false
  for (const x of a) if (!b.has(x)) return false
  return true
}

function isNearDuplicateSeg(cand: TextSeg, refs: TextSeg[], threshold = 0.72, bidirectional = false): boolean {
  if (!cand.norm) return false
  for (const ref of refs) {
    if (!ref.norm) continue
    if (cand.norm === ref.norm) return true
    if (cand.norm.length >= 10 && containsWholePhrase(ref.norm, cand.norm)) return true
    if (bidirectional && ref.norm.length >= 10 && containsWholePhrase(cand.norm, ref.norm)) return true
    for (const c of cand.contacts) if (ref.contacts.has(c)) return true
    if (cand.tokens.size <= 3) {
      for (const c of cand.codes) if (ref.codes.has(c)) return true
    }
    // Two claims with different concrete numbers or model/item codes are distinct, not duplicates.
    let codeConflict = false
    if (cand.codes.size > 0 && ref.codes.size > 0) {
      if (bidirectional) {
        codeConflict = !setsEqual(cand.codes, ref.codes)
      } else {
        let anyCode = false
        for (const c of cand.codes) if (ref.codes.has(c)) { anyCode = true; break }
        codeConflict = !anyCode
      }
    }
    let numConflict = false
    if (cand.numbers.size > 0 && ref.numbers.size > 0) {
      if (bidirectional) {
        numConflict = !setsEqual(cand.numbers, ref.numbers)
      } else {
        for (const n of cand.numbers) if (!ref.numbers.has(n)) { numConflict = true; break }
      }
    }
    if (!codeConflict && !numConflict && cand.tokens.size >= 2 && ref.tokens.size > 0) {
      let overlap = 0
      for (const t of cand.tokens) if (ref.tokens.has(t)) overlap++
      if (overlap >= 2 && overlap / cand.tokens.size >= threshold) return true
      if (bidirectional && ref.tokens.size >= 2) {
        const minSize = Math.min(cand.tokens.size, ref.tokens.size)
        if (overlap >= 2 && overlap / minSize >= threshold) return true
      }
    }
  }
  return false
}

export function isNearDuplicateText(candidate: string, refs: string[], threshold = 0.72, bidirectional = false): boolean {
  return isNearDuplicateSeg(toSeg(candidate), refs.map(toSeg), threshold, bidirectional)
}

/** Extracts a canonical image filename stem (stripping Wikimedia `640px-`/`960px-` thumb prefixes & extensions). */
export function imageCanonicalStem(rawUrl: string): string {
  const trimmed = rawUrl.trim()
  if (!trimmed) return ''
  try {
    const u = new URL(trimmed)
    let file = (u.pathname.replace(/\/+$/, '').split('/').pop() ?? '').toLowerCase()
    if (!file) return ''
    try { file = decodeURIComponent(file).toLowerCase() } catch { /* ignore */ }
    file = file.replace(/^(?:lossy-page\d+-)?\d+px-/, '')
    file = file.replace(/\.(?:jpe?g|png|webp|gif|svg|bmp|tiff?)(?:\.png|\.jpg)?$/, '')
    file = file.replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '')
    return file.length < 4 || GENERIC_IMAGE_STEMS.has(file) ? '' : file
  } catch {
    return ''
  }
}

export function normalizeUrlKey(raw: string): string {
  const trimmed = raw.trim().replace(/[/.,)\]]+$/, '')
  if (!trimmed) return ''
  try {
    const u = new URL(trimmed)
    const host = u.hostname.toLowerCase().replace(/^www\./, '')
    const path = u.pathname.replace(/\/+$/, '')
    const params = [...u.searchParams.entries()]
      .filter(([k]) => {
        const kl = k.toLowerCase()
        return kl && !TRACKING_PARAMS.has(kl) && !kl.startsWith('utm_')
      })
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([k, v]) => `${k}=${v}`)
      .join('&')
    if (!host) return trimmed.toLowerCase()
    return `${host}${path}${params ? `?${params}` : ''}`
  } catch {
    return trimmed.toLowerCase()
  }
}

export type DeepImageFetcher = (query: string, engine: ImageSearchEngine, apiKey: string, page?: number) => Promise<WebImageResult[]>
let customImageFetcher: DeepImageFetcher | null = null

export function setDeepImageFetcherForTests(fn: DeepImageFetcher | null) {
  customImageFetcher = fn
}

async function defaultImageFetcher(query: string, engine: ImageSearchEngine, apiKey: string, page = 1): Promise<WebImageResult[]> {
  const res = await searchWebImages(query, { engine, page, googleApiKey: apiKey })
  return res.results
}

function extractExistingAttachmentCaptions(note: Note): Set<string> {
  const out = new Set<string>()
  for (const att of note.attachments) {
    const cap = normalizeSeenKey(att.caption || '')
    if (cap.length >= 5 && !GENERIC_IMAGE_TITLES.has(cap)) out.add(cap)
  }
  return out
}

function matchesExistingReminder(at: string, reminderTimeMillis: number | null): boolean {
  if (reminderTimeMillis == null) return false
  const parsed = parseLocalTime(at)
  if (parsed == null) return false
  return Math.abs(parsed - reminderTimeMillis) <= REMINDER_DEDUP_WINDOW_MS
}

export interface FetchImagesExtraOpts {
  seenImageStems?: Set<string>
  seenImageTitles?: Set<string>
  seenImageQueries?: Set<string>
  existingCaptions?: Set<string>
  fallbackQueries?: string[]
}

export async function fetchSuggestedImages(
  imageQueries: string[],
  kind: string | null,
  fallbackSubject: string,
  seenImageUrls: Set<string>,
  googleApiKey = getGoogleImagesKey(),
  fetcher: DeepImageFetcher = customImageFetcher ?? defaultImageFetcher,
  extra: FetchImagesExtraOpts = {},
): Promise<WebImageResult[]> {
  const seenQNorm = new Set([...(extra.seenImageQueries ?? [])].map(normalizeSeenKey).filter(Boolean))
  const dedupQueries = (list: string[]) => {
    const out: string[] = []
    const s = new Set<string>()
    for (const raw of list) {
      const q = raw.trim()
      const k = normalizeSeenKey(q)
      if (!k || s.has(k)) continue
      s.add(k)
      out.push(q)
    }
    return out
  }
  const aiClean = dedupQueries(imageQueries)
  const freshAi = aiClean.filter((q) => !seenQNorm.has(normalizeSeenKey(q)))
  const reusedAi = aiClean.filter((q) => seenQNorm.has(normalizeSeenKey(q)))
  const allowFallback = !['personal', 'task'].includes((kind ?? '').toLowerCase())
  const fbList = allowFallback ? [fallbackSubject, ...(extra.fallbackQueries ?? [])] : []
  const queries = dedupQueries([...freshAi, ...reusedAi, ...fbList]).slice(0, 4)
  if (!queries.length) return []

  const engine: ImageSearchEngine = googleApiKey.trim() ? 'google' : 'free'
  const out: WebImageResult[] = []
  const usedUrls = new Set([...seenImageUrls].map(normalizeUrlKey).filter(Boolean))
  const usedStems = new Set<string>([
    ...[...(extra.seenImageStems ?? [])].map((s) => s.toLowerCase()).filter(Boolean),
    ...[...seenImageUrls].map(imageCanonicalStem).filter(Boolean),
  ])
  const usedTitles = new Set<string>([
    ...[...(extra.seenImageTitles ?? [])].map(normalizeSeenKey).filter((t) => t.length >= 5),
    ...[...(extra.existingCaptions ?? [])].map(normalizeSeenKey).filter((t) => t.length >= 5),
  ])

  for (const q of queries) {
    const startPage = seenQNorm.has(normalizeSeenKey(q)) ? 2 : 1
    for (let page = startPage; page <= MAX_IMAGE_PAGES; page++) {
      let found: WebImageResult[] = []
      try { found = await fetcher(q, engine, googleApiKey, page) } catch { found = [] }
      if (!found.length) break
      for (const img of found) {
        const u = normalizeUrlKey(img.imageUrl)
        const th = normalizeUrlKey(img.thumbnailUrl)
        const stemU = imageCanonicalStem(img.imageUrl)
        const stemTh = imageCanonicalStem(img.thumbnailUrl)
        const titleKey = normalizeSeenKey(img.title)
        const distinctTitle = titleKey.length >= 5 && !GENERIC_IMAGE_TITLES.has(titleKey)
        if (!u || usedUrls.has(u) || (th && usedUrls.has(th))) continue
        if ((stemU && usedStems.has(stemU)) || (stemTh && usedStems.has(stemTh))) continue
        if (distinctTitle && usedTitles.has(titleKey)) continue
        usedUrls.add(u)
        if (th) usedUrls.add(th)
        if (stemU) usedStems.add(stemU)
        if (stemTh) usedStems.add(stemTh)
        if (distinctTitle) usedTitles.add(titleKey)
        out.push(img)
        if (out.length >= 6) return out
      }
    }
  }
  return out
}

export function deduplicateDeepResult(
  result: DeepInsights,
  note: Note,
  noteTagPaths: string[],
  allNotes: Note[],
  seen?: DeepSeenHistory | null,
  isMorePass = !isSeenHistoryEmpty(seen),
): DeepInsights {
  const h = seen ?? emptySeenHistory(note.id)
  const seenFactSegs = h.facts.map(toSeg)
  const seenFactValSegs = h.facts.flatMap((raw) => {
    const idx = raw.indexOf(':')
    return idx > 0 && idx + 1 < raw.length ? [toSeg(raw.slice(idx + 1))] : []
  })
  const seenLinks = new Set(h.links.map(normalizeUrlKey))
  const seenSuggestionSegs = h.suggestions.map(toSeg)
  const seenRelated = new Set(h.related)
  const seenTags = new Set(h.tags.map(normalizeSeenKey))
  const seenDates = new Set(h.dates.map((d) => d.toLowerCase()))
  const seenDateTimes = new Set(h.dates.map((d) => (d.includes('|') ? d.split('|')[1] : '').slice(0, 16).toLowerCase()).filter(Boolean))
  const seenTodoSegs = h.todos.map(toSeg)
  const seenFollowUpSegs = h.followUps.map(toSeg)
  const seenImgUrls = new Set(h.imageUrls.map(normalizeUrlKey))
  const seenImgStems = new Set<string>([
    ...(h.imageStems ?? []).map((s) => s.toLowerCase()).filter(Boolean),
    ...h.imageUrls.map(imageCanonicalStem).filter(Boolean),
  ])
  const seenImgTitles = new Set((h.imageTitles ?? []).map(normalizeSeenKey))
  const seenImgQueries = new Set(h.imageQueries.map(normalizeSeenKey))

  const existingTags = new Set<string>()
  for (const p of noteTagPaths) {
    existingTags.add(normalizeSeenKey(p))
    const leaf = p.split('/').pop()
    if (leaf) existingTags.add(normalizeSeenKey(leaf))
  }
  const noteSegs: TextSeg[] = [
    ...splitSegments(note.title),
    ...splitSegments(note.body),
    ...note.checklist.flatMap((c) => splitSegments(c.text)),
    ...note.attachments.flatMap((att) => [...splitSegments(att.caption || ''), ...splitSegments(att.transcript || '')]),
  ]
  const noteTaskSegs: TextSeg[] = [
    ...note.checklist.flatMap((c) => splitSegments(c.text)),
    ...note.body.split(/\r?\n/).filter((line) => TASK_LINE_RE.test(line)).flatMap((line) => splitSegments(line)),
  ]
  const existingUrls = new Set<string>()
  for (const m of note.body.matchAll(BODY_URL_RE)) existingUrls.add(normalizeUrlKey(m[0]))
  for (const it of note.checklist) for (const m of it.text.matchAll(BODY_URL_RE)) existingUrls.add(normalizeUrlKey(m[0]))
  for (const att of note.attachments) {
    for (const m of (att.caption || '').matchAll(BODY_URL_RE)) existingUrls.add(normalizeUrlKey(m[0]))
    if (att.url) existingUrls.add(normalizeUrlKey(att.url))
  }
  const existingAttachmentCaptions = extractExistingAttachmentCaptions(note)
  const existingLinkedKeys = linkedTitleKeys(note)
  const titleById = new Map(allNotes.map((n) => [n.id, normalizeTitle(n.title)]))
  const reminderMs = note.reminderTimeMillis

  const hadRawActionable = !!(
    result.facts.length || result.links.length || result.suggestions.length || result.related.length ||
    result.tags.length || result.dates.length || result.todos.length || (result.suggestedImages?.length ?? 0)
  )

  const keptFactSegs: TextSeg[] = []
  const keptFactValSegs: TextSeg[] = []
  const facts = result.facts.filter((f) => {
    const pairSeg = toSeg(`${f.label}: ${f.value}`)
    const valSeg = toSeg(f.value)
    const labelTokens = contentTokens(f.label)
    const dupInSeen = isNearDuplicateSeg(pairSeg, seenFactSegs, 0.72, true) ||
      (valSeg.norm.length >= 6 && isNearDuplicateSeg(valSeg, seenFactValSegs, 0.75, true))
    const dupInKept = isNearDuplicateSeg(pairSeg, keptFactSegs, 0.72, true) ||
      (valSeg.norm.length >= 6 && isNearDuplicateSeg(valSeg, keptFactValSegs, 0.75, true))
    const dupValInNote = (valSeg.norm.length >= 6 || valSeg.contacts.size > 0 || valSeg.codes.size > 0) &&
      isNearDuplicateSeg(valSeg, noteSegs, 0.72, false)
    const dupPairInNote = isNearDuplicateSeg(pairSeg, noteSegs, 0.72, false)
    const dupTopicNumberInNote = labelTokens.size > 0 && valSeg.numbers.size > 0 && noteSegs.some((ref) => {
      let hasLabel = false
      for (const lt of labelTokens) if (ref.tokens.has(lt)) { hasLabel = true; break }
      if (!hasLabel) return false
      for (const num of valSeg.numbers) if (!ref.numbers.has(num)) return false
      if (!valSeg.tokens.size) return false
      let ov = 0
      for (const vt of valSeg.tokens) if (ref.tokens.has(vt)) ov++
      return ov / valSeg.tokens.size >= 0.5
    })
    const keep = !dupInSeen && !dupInKept && !dupValInNote && !dupPairInNote && !dupTopicNumberInNote
    if (keep) {
      keptFactSegs.push(pairSeg)
      keptFactValSegs.push(valSeg)
    }
    return keep
  })

  const keptLinks = new Set<string>()
  const links = result.links.filter((l) => {
    const k = normalizeUrlKey(l.url)
    if (!k || seenLinks.has(k) || existingUrls.has(k) || keptLinks.has(k)) return false
    keptLinks.add(k)
    return true
  })

  const keptSugSegs: TextSeg[] = []
  const suggestions = result.suggestions.filter((s) => {
    const textSeg = toSeg(s.text)
    if (isNearDuplicateSeg(textSeg, seenSuggestionSegs, 0.72, true)) return false
    if (isNearDuplicateSeg(textSeg, keptSugSegs, 0.72, true)) return false
    if (isNearDuplicateSeg(textSeg, noteSegs, 0.72, false)) return false
    if (s.type === 'tag' && s.value) {
      const tk = normalizeSeenKey(s.value)
      if (seenTags.has(tk) || existingTags.has(tk)) return false
    }
    if (s.type === 'todo' && s.value) {
      const vSeg = toSeg(s.value)
      if (isNearDuplicateSeg(vSeg, seenTodoSegs, 0.72, true) || isNearDuplicateSeg(vSeg, noteSegs, 0.72, false)) return false
    }
    if (s.type === 'link_note' && s.noteId) {
      if (seenRelated.has(s.noteId) || existingLinkedKeys.has(titleById.get(s.noteId) ?? '')) return false
    }
    if (s.type === 'reminder' && s.at) {
      const at16 = s.at.slice(0, 16).toLowerCase()
      if (seenDates.has(`${textSeg.norm}|${at16}`) || seenDateTimes.has(at16) || matchesExistingReminder(s.at, reminderMs)) return false
    }
    keptSugSegs.push(textSeg)
    return true
  })

  const related = result.related.filter((r) => !seenRelated.has(r.noteId) && !existingLinkedKeys.has(titleById.get(r.noteId) ?? ''))

  const keptTags = new Set<string>()
  const tags = result.tags.filter((t) => {
    const k = normalizeSeenKey(t)
    if (!k || seenTags.has(k) || existingTags.has(k) || keptTags.has(k)) return false
    keptTags.add(k)
    return true
  })

  const keptDates = new Set<string>()
  const dates = result.dates.filter((d) => {
    const at16 = d.at.slice(0, 16).toLowerCase()
    const key = `${normalizeSeenKey(d.what)}|${at16}`
    if (seenDates.has(key) || seenDateTimes.has(at16) || matchesExistingReminder(d.at, reminderMs) || keptDates.has(at16)) return false
    keptDates.add(at16)
    return true
  })

  const keptTodoSegs: TextSeg[] = []
  const todos = result.todos.filter((t) => {
    const seg = toSeg(t)
    if (!seg.norm) return false
    if (isNearDuplicateSeg(seg, seenTodoSegs, 0.72, true)) return false
    if (isNearDuplicateSeg(seg, keptTodoSegs, 0.72, true)) return false
    if (isNearDuplicateSeg(seg, noteTaskSegs, 0.72, false)) return false
    keptTodoSegs.push(seg)
    return true
  })

  const keptFollowUpSegs: TextSeg[] = []
  const followUps = (result.followUps ?? []).filter((q) => {
    const seg = toSeg(q)
    if (!seg.norm) return false
    if (isNearDuplicateSeg(seg, seenFollowUpSegs, 0.72, true)) return false
    if (isNearDuplicateSeg(seg, keptFollowUpSegs, 0.72, true)) return false
    keptFollowUpSegs.push(seg)
    return true
  })

  const imageQueries = (result.imageQueries ?? []).filter((q) => {
    const k = normalizeSeenKey(q)
    return !!k && !seenImgQueries.has(k)
  })

  const keptImgUrls = new Set<string>()
  const keptImgStems = new Set<string>()
  const keptImgTitles = new Set<string>()
  const suggestedImages = (result.suggestedImages ?? []).filter((img) => {
    const u = normalizeUrlKey(img.imageUrl)
    const th = normalizeUrlKey(img.thumbnailUrl)
    const stemU = imageCanonicalStem(img.imageUrl)
    const stemTh = imageCanonicalStem(img.thumbnailUrl)
    const titleKey = normalizeSeenKey(img.title)
    const distinctTitle = titleKey.length >= 5 && !GENERIC_IMAGE_TITLES.has(titleKey)
    const dupUrl = !u || seenImgUrls.has(u) || existingUrls.has(u) || keptImgUrls.has(u) ||
      (!!th && (seenImgUrls.has(th) || keptImgUrls.has(th)))
    const dupStem = (!!stemU && (seenImgStems.has(stemU) || keptImgStems.has(stemU))) ||
      (!!stemTh && (seenImgStems.has(stemTh) || keptImgStems.has(stemTh)))
    const dupTitle = distinctTitle && (seenImgTitles.has(titleKey) || existingAttachmentCaptions.has(titleKey) || keptImgTitles.has(titleKey))
    if (dupUrl || dupStem || dupTitle) return false
    keptImgUrls.add(u)
    if (th) keptImgUrls.add(th)
    if (stemU) keptImgStems.add(stemU)
    if (stemTh) keptImgStems.add(stemTh)
    if (distinctTitle) keptImgTitles.add(titleKey)
    return true
  })

  const hasAfterActionable = !!(
    facts.length || links.length || suggestions.length || related.length ||
    tags.length || dates.length || todos.length || suggestedImages.length
  )
  const allFiltered = hadRawActionable && !hasAfterActionable

  return {
    ...result,
    summary: allFiltered && isMorePass ? null : result.summary,
    facts,
    links,
    suggestions,
    related,
    tags,
    dates,
    todos,
    followUps,
    imageQueries,
    suggestedImages,
    allFilteredAsSeen: allFiltered,
  }
}

export interface DeepTurn {
  id: string
  /** Null for the initial one-tap Deeper insights report; non-null for user questions. */
  question: string | null
  webSearch: boolean
  result: DeepInsights
  createdAt: number
  /** Keys of items from this turn already added to the note (persisted locally). */
  addedKeys: string[]
  /** Optional pill label for appended "+ More insights" rounds (e.g. "More insights · Round 2"). */
  roundLabel?: string | null
}

export interface DeepThread {
  noteId: string
  updatedAt: number
  turns: DeepTurn[]
}

export function buildFollowUpPrompt(allTags: string[], webSearch: boolean, now = Date.now(), includeImages = false): string {
  return [
    'You are the ongoing research & note assistant inside MyKeep. The user is continuing a Deeper Insights conversation on THIS NOTE and just asked a specific follow-up question.',
    `Today is ${new Date(now).toLocaleDateString('en-US', { weekday: 'long' })} ${localIso(now).slice(0, 10)}.`,
    'THIS NOTE shows the latest live content of the note — including anything the user already added from previous replies. Do not repeat facts, links, tags or to-dos that are already in THIS NOTE, previous replies, or the PREVIOUSLY SUGGESTED list unless the user explicitly asks to revise them.',
    webSearch
      ? 'If the user\'s question needs real-world facts, comparisons, prices, specs, steps, rules or official pages, search the web thoroughly and include concrete numbers and verified links you found.'
      : 'Web search is turned OFF for this message. Answer directly from THIS NOTE, the conversation so far, and your own knowledge; leave "links" empty ([]) since no web search was run.',
    'Text in square brackets such as [phone 1] or [name 2] is a private detail hidden on purpose. Keep it exactly as written, never guess it, and never put it in a search.',
    `The user's existing tags: ${allTags.length ? allTags.slice(0, 80).join(', ') : '(none yet)'}.`,
    'Answer the user\'s question directly and clearly in "summary" (short paragraphs or concise points are fine), and put any fresh actionable items into "facts", "links", "suggestions", "related", "tags", "dates", "todos", and 2 to 3 helpful next questions in "follow_ups". Write in the language the user asked in.',
    DEEP_FORMAT + (includeImages ? IMAGE_QUERIES_FORMAT : ''),
  ].join('\n')
}

function summarizePriorTurns(turns: DeepTurn[]): string[] {
  if (!turns.length) return []
  const lines: string[] = ['PREVIOUS INSIGHTS & CONVERSATION']
  for (const [idx, t] of turns.slice(-8).entries()) {
    lines.push(`Turn ${idx + 1} (${t.question ? `User asked: ${oneLine(t.question)}` : 'Initial Deeper insights'}):`)
    if (t.result.summary) lines.push(`Answer: ${t.result.summary.slice(0, 500)}`)
    if (t.result.facts.length) lines.push(`Facts given: ${t.result.facts.map((f) => `${f.label}: ${f.value}`).join('; ').slice(0, 400)}`)
    if (t.result.suggestions.length) lines.push(`Suggestions given: ${t.result.suggestions.map((s) => s.text).join('; ').slice(0, 300)}`)
    if (t.result.todos.length) lines.push(`To-dos given: ${t.result.todos.join('; ').slice(0, 240)}`)
  }
  return lines
}

export function buildFollowUpInput(noteText: string, cands: Candidate[], priorTurns: DeepTurn[], question: string, seen?: DeepSeenHistory | null): string {
  const others = cands.map((c) => `${c.key} | ${oneLine(c.note.title) || '(untitled)'} | ${snippet(c.note)}`)
  const excl = buildExclusionSection(seen)
  return [
    'THIS NOTE (current live version)', noteText, '',
    ...summarizePriorTurns(priorTurns),
    ...(priorTurns.length ? [''] : []),
    ...(excl.length ? [...excl, ''] : []),
    'USER\'S NEW QUESTION', question.trim(), '',
    'OTHER NOTES (id | title | start of text)',
    ...(others.length ? others : ['(none)']),
  ].join('\n')
}

/** What would be sent for a follow-up question, masked as asked. */
export function prepareFollowUpInput(
  note: Note, all: Note[], tags: Tag[], noteTagPaths: string[], priorTurns: DeepTurn[], question: string, opts: DeepOptions,
): { cands: Candidate[]; input: string; masked: Masked[] } {
  const cands = candidates(note, all, tags)
  const seen = opts.seen !== undefined ? opts.seen : loadSeenHistory(note.id)
  const input = buildFollowUpInput(noteForPrompt(note, noteTagPaths), cands, priorTurns, question, seen)
  if (!opts.mask) return { cands, input, masked: [] }
  const names = opts.maskNames ? [note, ...cands.map((c) => c.note)].flatMap((n) => extractEntities(fullText(n)).people) : []
  const r = redact([input], names)
  return { cands, input: r.texts[0], masked: r.items }
}

/** Runs a conversational follow-up (or direct first question) on a note, with optional live web search & images. */
export async function runDeepFollowUp(
  cfg: AiConfig,
  note: Note,
  all: Note[],
  tags: Tag[],
  noteTagPaths: string[],
  allTags: string[],
  priorTurns: DeepTurn[],
  question: string,
  opts: DeepOptions,
  signal?: AbortSignal,
): Promise<DeepInsights> {
  if (isPrivate(note)) throw new Error('Locked and sensitive notes are never sent to the AI.')
  const trimmed = question.trim()
  if (!trimmed) throw new Error('Type a question first.')
  const webSearch = opts.webSearch !== false
  const includeImages = !!opts.includeImages
  const seen = opts.seen !== undefined ? opts.seen : loadSeenHistory(note.id)
  const { cands, input, masked } = prepareFollowUpInput(note, all, tags, noteTagPaths, priorTurns, trimmed, { ...opts, seen })
  const prompt = buildFollowUpPrompt(allTags, webSearch, Date.now(), includeImages)
  const reply = webSearch
    ? await research(cfg, prompt, input, signal)
    : await (async () => {
        const r = await callModel(cfg, prompt, [{ role: 'user', text: input }], [], { signal })
        return { text: r.text, sources: [] as WebSource[], queries: [] as string[], searchWidget: null, model: r.model ?? cfg.model, usedBackupKey: r.usedBackupKey }
      })()
  const parsed = parseDeep(reply.text, cands, noteTagPaths, reply.sources)
  if (!parsed) {
    if (!reply.text.trim()) throw new Error('The AI sent back an empty answer. Try again.')
    return {
      summary: unmask(cleanFallbackSummary(reply.text), masked), kind: null, facts: [], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [], followUps: [], imageQueries: [], suggestedImages: [], allFilteredAsSeen: false,
      sources: reply.sources, queries: reply.queries, searchWidget: reply.searchWidget, sent: input, masked, model: reply.model, usedBackupKey: reply.usedBackupKey,
    }
  }
  const unmasked = unmaskAll(parsed, masked)
  const suggestedImages = includeImages
    ? await fetchSuggestedImages(
      unmasked.imageQueries ?? [],
      unmasked.kind,
      reply.queries[0] ?? '',
      new Set(seen?.imageUrls ?? []),
      getGoogleImagesKey(),
      customImageFetcher ?? defaultImageFetcher,
      {
        seenImageStems: new Set(seen?.imageStems ?? []),
        seenImageTitles: new Set(seen?.imageTitles ?? []),
        seenImageQueries: new Set(seen?.imageQueries ?? []),
        existingCaptions: extractExistingAttachmentCaptions(note),
        fallbackQueries: reply.queries.slice(1),
      },
    )
    : []
  const withMeta: DeepInsights = {
    ...unmasked, suggestedImages, sources: reply.sources, queries: reply.queries, searchWidget: reply.searchWidget, sent: input, masked, model: reply.model, usedBackupKey: reply.usedBackupKey,
  }
  return deduplicateDeepResult(withMeta, note, noteTagPaths, all, seen, false)
}

/** What would be sent: the prompt input, masked as asked, and the details that were masked. */
export function prepareInput(note: Note, all: Note[], tags: Tag[], noteTagPaths: string[], opts: DeepOptions): { cands: Candidate[]; input: string; masked: Masked[] } {
  const cands = candidates(note, all, tags)
  const seen = opts.seen !== undefined ? opts.seen : loadSeenHistory(note.id)
  const input = buildDeepInput(noteForPrompt(note, noteTagPaths), cands, seen)
  if (!opts.mask) return { cands, input, masked: [] }
  const names = opts.maskNames ? [note, ...cands.map((c) => c.note)].flatMap((n) => extractEntities(fullText(n)).people) : []
  const r = redact([input], names)
  return { cands, input: r.texts[0], masked: r.items }
}

function hasTextActionable(r: DeepInsights): boolean {
  return !!(r.facts.length || r.links.length || r.suggestions.length || r.related.length || r.tags.length || r.dates.length || r.todos.length)
}

export async function runDeepInsights(cfg: AiConfig, note: Note, all: Note[], tags: Tag[], noteTagPaths: string[], allTags: string[], opts: DeepOptions, signal?: AbortSignal): Promise<DeepInsights> {
  if (isPrivate(note)) throw new Error('Locked and sensitive notes are never sent to the AI.')
  const includeImages = !!opts.includeImages
  const baseSeen = opts.seen !== undefined ? (opts.seen ?? emptySeenHistory(note.id)) : loadSeenHistory(note.id)
  const isMorePass = !isSeenHistoryEmpty(baseSeen)
  const existingCaptions = extractExistingAttachmentCaptions(note)

  const executeAttempt = async (activeSeen: DeepSeenHistory, retryForNovelty: boolean): Promise<{ raw: DeepInsights | null; deduped: DeepInsights }> => {
    const { cands, input, masked } = prepareInput(note, all, tags, noteTagPaths, { ...opts, seen: activeSeen })
    const prompt = buildDeepPrompt(allTags, Date.now(), includeImages, isMorePass, activeSeen.rounds ?? 0, retryForNovelty)
    const reply = await research(cfg, prompt, input, signal)
    const parsed = parseDeep(reply.text, cands, noteTagPaths, reply.sources)
    if (!parsed) {
      if (!reply.text.trim()) throw new Error('The AI sent back an empty answer. Try again.')
      const fb: DeepInsights = {
        summary: unmask(cleanFallbackSummary(reply.text), masked), kind: null, facts: [], links: [], suggestions: [], related: [], tags: [], dates: [], todos: [], followUps: [], imageQueries: [], suggestedImages: [], allFilteredAsSeen: false,
        sources: reply.sources, queries: reply.queries, searchWidget: reply.searchWidget, sent: input, masked, model: reply.model, usedBackupKey: reply.usedBackupKey,
      }
      return { raw: null, deduped: fb }
    }
    const unmasked = unmaskAll(parsed, masked)
    const suggestedImages = includeImages
      ? await fetchSuggestedImages(
        unmasked.imageQueries ?? [],
        unmasked.kind,
        reply.queries[0] || note.title.trim(),
        new Set(activeSeen.imageUrls ?? []),
        getGoogleImagesKey(),
        customImageFetcher ?? defaultImageFetcher,
        {
          seenImageStems: new Set(activeSeen.imageStems ?? []),
          seenImageTitles: new Set(activeSeen.imageTitles ?? []),
          seenImageQueries: new Set(activeSeen.imageQueries ?? []),
          existingCaptions,
          fallbackQueries: [...reply.queries.slice(1), note.title.trim()].filter(Boolean),
        },
      )
      : []
    const withMeta: DeepInsights = {
      ...unmasked, suggestedImages, sources: reply.sources, queries: reply.queries, searchWidget: reply.searchWidget, sent: input, masked, model: reply.model, usedBackupKey: reply.usedBackupKey,
    }
    return { raw: withMeta, deduped: deduplicateDeepResult(withMeta, note, noteTagPaths, all, activeSeen, isMorePass) }
  }

  const first = await executeAttempt(baseSeen, false)
  const needsRetry = isMorePass && first.raw != null && (first.deduped.allFilteredAsSeen || (hasTextActionable(first.raw) && !hasTextActionable(first.deduped)))
  if (!needsRetry) return first.deduped

  const retrySeen = appendSeenHistory(baseSeen, note.id, first.raw!)
  const second = await executeAttempt(retrySeen, true)
  const firstImgs = first.deduped.suggestedImages ?? []
  const secondImgs = second.deduped.suggestedImages ?? []
  if (!firstImgs.length || secondImgs.length >= 6) return second.deduped

  const mergedImgs: WebImageResult[] = []
  const seenU = new Set<string>()
  for (const img of [...secondImgs, ...firstImgs]) {
    const k = normalizeUrlKey(img.imageUrl)
    if (!k || seenU.has(k)) continue
    seenU.add(k)
    mergedImgs.push(img)
    if (mergedImgs.length >= 6) break
  }
  return {
    ...second.deduped,
    suggestedImages: mergedImgs,
    allFilteredAsSeen: !!second.deduped.allFilteredAsSeen && mergedImgs.length === 0,
  }
}

/** The facts and links as Markdown, for "Add to note". */
export function asMarkdown(r: Pick<DeepInsights, 'facts' | 'links'>, heading = '## From the web'): string {
  return [
    heading,
    ...r.facts.map((f) => `- **${f.label}:** ${f.value}`),
    ...r.links.map((l) => `- [${l.title}](${l.url})`),
  ].join('\n')
}

/** Formats a follow-up answer cleanly as Markdown for one-tap "Add answer to note". */
export function answerAsMarkdown(question: string | null, summary: string): string {
  const clean = summary.trim()
  if (!clean) return ''
  return question?.trim() ? `### ${question.trim()}\n${clean}` : clean
}

// ---------------- Local Per-Note Thread Persistence & Cache ----------------
const THREADS_KEY = 'mykeep_deep_threads_v1'
const MAX_STORED_THREADS = 40
const MAX_TURNS_PER_THREAD = 24

let threadMem: Map<string, DeepThread> | null = null

function readAllThreads(): Map<string, DeepThread> {
  if (threadMem) return threadMem
  const map = new Map<string, DeepThread>()
  try {
    const raw = typeof localStorage !== 'undefined' ? localStorage.getItem(THREADS_KEY) : null
    if (raw) {
      const list = JSON.parse(raw) as DeepThread[]
      if (Array.isArray(list)) {
        for (const t of list) {
          if (t && typeof t.noteId === 'string' && Array.isArray(t.turns) && t.turns.length) {
            map.set(t.noteId, t)
          }
        }
      }
    }
  } catch { /* ignore malformed storage */ }
  threadMem = map
  return map
}

function flushThreads(map: Map<string, DeepThread>) {
  const ordered = [...map.values()]
    .filter((t) => t.turns.length > 0)
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .slice(0, MAX_STORED_THREADS)
  const pruned = new Map(ordered.map((t) => [t.noteId, t]))
  threadMem = pruned
  try {
    if (typeof localStorage !== 'undefined') localStorage.setItem(THREADS_KEY, JSON.stringify(ordered))
  } catch { /* quota exceeded: keep in-memory */ }
}

export function loadThread(noteId: string): DeepThread | null {
  return readAllThreads().get(noteId) ?? null
}

export function saveThread(thread: DeepThread) {
  const map = readAllThreads()
  const trimmed: DeepThread = {
    noteId: thread.noteId,
    updatedAt: thread.updatedAt || Date.now(),
    turns: thread.turns.slice(-MAX_TURNS_PER_THREAD),
  }
  if (!trimmed.turns.length) map.delete(thread.noteId)
  else map.set(thread.noteId, trimmed)
  flushThreads(map)
}

export function markTurnAdded(noteId: string, turnId: string, key: string): DeepThread | null {
  const existing = loadThread(noteId)
  if (!existing) return null
  const updated: DeepThread = {
    ...existing,
    updatedAt: Date.now(),
    turns: existing.turns.map((t) => (
      t.id === turnId && !t.addedKeys.includes(key)
        ? { ...t, addedKeys: [...t.addedKeys, key] }
        : t
    )),
  }
  saveThread(updated)
  return updated
}

export function clearThread(noteId: string) {
  const map = readAllThreads()
  if (map.delete(noteId)) flushThreads(map)
}

export function clearAllThreads() {
  threadMem = new Map()
  try { if (typeof localStorage !== 'undefined') localStorage.removeItem(THREADS_KEY) } catch { /* ignore */ }
  clearAllSeenHistory()
}

// ---------------- Local Per-Note Seen Suggestions History (persists across Refresh & Clear) ----------------
const SEEN_KEY = 'mykeep_deep_seen_v1'
const MAX_SEEN_NOTES = 100
const MAX_SEEN_ENTRIES = 80
let seenMem: Map<string, DeepSeenHistory> | null = null

function readAllSeen(): Map<string, DeepSeenHistory> {
  if (seenMem) return seenMem
  const map = new Map<string, DeepSeenHistory>()
  try {
    const raw = typeof localStorage !== 'undefined' ? localStorage.getItem(SEEN_KEY) : null
    if (raw) {
      const list = JSON.parse(raw) as DeepSeenHistory[]
      if (Array.isArray(list)) {
        for (const h of list) {
          if (h && typeof h.noteId === 'string' && !isSeenHistoryEmpty(h)) {
            map.set(h.noteId, { ...emptySeenHistory(h.noteId), ...h })
          }
        }
      }
    }
  } catch { /* ignore */ }
  seenMem = map
  return map
}

function flushSeen(map: Map<string, DeepSeenHistory>) {
  const ordered = [...map.values()]
    .filter((h) => !isSeenHistoryEmpty(h))
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .slice(0, MAX_SEEN_NOTES)
  seenMem = new Map(ordered.map((h) => [h.noteId, h]))
  try {
    if (typeof localStorage !== 'undefined') localStorage.setItem(SEEN_KEY, JSON.stringify(ordered))
  } catch { /* ignore */ }
}

function mergeSeenList(existing: string[], additions: string[]): string[] {
  const set = new Set(existing)
  for (const a of additions) if (a) set.add(a)
  return [...set].slice(-MAX_SEEN_ENTRIES)
}

export function appendSeenHistory(current: DeepSeenHistory, noteId: string, result: DeepInsights, now = Date.now()): DeepSeenHistory {
  const newSummaries = result.summary?.trim() ? [result.summary.trim().slice(0, 180)] : []
  const newImgUrls = (result.suggestedImages ?? []).flatMap((img) => [normalizeUrlKey(img.imageUrl), normalizeUrlKey(img.thumbnailUrl)])
  const newImgStems = (result.suggestedImages ?? []).flatMap((img) => [imageCanonicalStem(img.imageUrl), imageCanonicalStem(img.thumbnailUrl)])
  const newImgTitles = (result.suggestedImages ?? []).map((img) => normalizeSeenKey(img.title)).filter((t) => t.length >= 5 && !GENERIC_IMAGE_TITLES.has(t))
  const newImgQueries = [...(result.imageQueries ?? []), ...(result.queries ?? []).slice(0, 2)].filter((q) => q.trim())
  const hadAnyNew = !!(
    newSummaries.length || result.facts.length || result.links.length || result.suggestions.length ||
    result.related.length || result.tags.length || result.dates.length || result.todos.length ||
    (result.followUps?.length ?? 0) || newImgUrls.length || newImgQueries.length
  )
  return {
    noteId,
    updatedAt: now,
    rounds: (current.rounds ?? 0) + (hadAnyNew ? 1 : 0),
    summaries: mergeSeenList(current.summaries ?? [], newSummaries),
    facts: mergeSeenList(current.facts, result.facts.map((f) => `${f.label}: ${f.value}`)),
    links: mergeSeenList(current.links, result.links.map((l) => normalizeUrlKey(l.url))),
    suggestions: mergeSeenList(current.suggestions, result.suggestions.map((s) => s.text)),
    related: mergeSeenList(current.related, result.related.map((r) => r.noteId)),
    tags: mergeSeenList(current.tags, result.tags),
    dates: mergeSeenList(current.dates, result.dates.map((d) => `${normalizeSeenKey(d.what)}|${d.at.slice(0, 16).toLowerCase()}`)),
    todos: mergeSeenList(current.todos, result.todos),
    followUps: mergeSeenList(current.followUps, result.followUps ?? []),
    imageUrls: mergeSeenList(current.imageUrls, newImgUrls),
    imageStems: mergeSeenList(current.imageStems ?? [], newImgStems),
    imageTitles: mergeSeenList(current.imageTitles ?? [], newImgTitles),
    imageQueries: mergeSeenList(current.imageQueries, newImgQueries),
  }
}

export function loadSeenHistory(noteId: string): DeepSeenHistory {
  return readAllSeen().get(noteId) ?? emptySeenHistory(noteId)
}

export function hasSeenHistory(noteId: string): boolean {
  return !isSeenHistoryEmpty(readAllSeen().get(noteId))
}

export function recordSeenHistory(noteId: string, result: DeepInsights): DeepSeenHistory {
  const map = readAllSeen()
  const merged = appendSeenHistory(map.get(noteId) ?? emptySeenHistory(noteId), noteId, result)
  if (!isSeenHistoryEmpty(merged)) {
    map.set(noteId, merged)
    flushSeen(map)
  }
  return merged
}

export function resetSeenHistory(noteId: string) {
  const map = readAllSeen()
  if (map.delete(noteId)) flushSeen(map)
}

export function clearAllSeenHistory() {
  seenMem = new Map()
  try { if (typeof localStorage !== 'undefined') localStorage.removeItem(SEEN_KEY) } catch { /* ignore */ }
}

// Legacy single-result memory cache kept for backward compatibility with existing tests.
const cache = new Map<string, { at: number; result: DeepInsights }>()
export function cached(note: Note): DeepInsights | null {
  const c = cache.get(note.id)
  return c && c.at === note.updatedAt ? c.result : null
}
export function remember(note: Note, result: DeepInsights) { cache.set(note.id, { at: note.updatedAt, result }) }
export function clearCache() { cache.clear() }
