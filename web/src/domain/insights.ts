// Knowledge and insight features shared by both apps (port: Insights.kt).
// Everything here is pure and runs on the device: Ask MyKeep, related notes, tag suggestions,
// entity extraction, the knowledge graph, search parsing, receipts, habits, journal, stats,
// random and resurfaced notes, follow-up times and the daily summary.

import { isPrivate, sortedChecklist, type Note, type Tag } from '../model'
import { extractLinkTargets, resolveLink } from './notes'

// ---------------- Text ----------------
const STOPWORDS = new Set((
  'a an and are as at be been but by can could did do does for from had has have he her his how i if in into is it its ' +
  'me my no not of on or our she so than that the their them then there these they this to too up us was we were what ' +
  'when where which who why will with would you your about after again all also am any because before being both each ' +
  'few further here just more most must now only other over own same should some such through under until very while ' +
  'yes yet get got let lets im ive dont doesnt didnt cant wont isnt'
).split(' '))

/** Lower-case words of [text] without stop words; a trailing plural "s" is dropped so "receipts" matches "receipt". */
export function tokenize(text: string): string[] {
  const out: string[] = []
  for (const raw of text.toLowerCase().replace(/['’]/g, '').split(/[^\p{L}\p{N}]+/u)) {
    if (raw.length < 2 || STOPWORDS.has(raw)) continue
    out.push(stem(raw))
  }
  return out
}

function stem(w: string): string {
  if (w.length > 4 && w.endsWith('ies')) return w.slice(0, -3) + 'y'
  if (w.length > 4 && (w.endsWith('sses') || w.endsWith('xes') || w.endsWith('ches') || w.endsWith('shes'))) return w.slice(0, -2)
  if (w.length > 3 && w.endsWith('s') && !w.endsWith('ss') && !w.endsWith('us') && !w.endsWith('is')) return w.slice(0, -1)
  return w
}

/** Everything a note says, attachments' captions and recognised text included. */
export function fullText(n: Note): string {
  return [n.title, n.body, ...sortedChecklist(n).map((c) => c.text), ...n.attachments.map((a) => `${a.caption} ${a.transcript}`),
    n.locationName ?? '', n.locationAddress ?? ''].filter((s) => s.trim()).join('\n')
}

/** Notes that insight features may read: not trashed, not locked or sensitive. */
export function readableNotes(notes: Note[]): Note[] {
  return notes.filter((n) => !n.isTrashed && !isPrivate(n))
}

/** Splits text into passages: sentences, list lines and checklist items, each at most ~300 characters. */
export function splitPassages(text: string): string[] {
  const out: string[] = []
  for (const line of text.split('\n')) {
    const l = line.replace(/^\s*(?:[-*•]|\d+[.)]|\[[ xX]])\s+/, '').trim()
    if (!l) continue
    const sentences = l.split(/(?<=[.!?])\s+(?=[\p{Lu}\p{N}"“(])/u)
    for (const s of sentences) {
      const t = s.trim()
      if (!t) continue
      if (t.length <= 300) out.push(t)
      else for (let i = 0; i < t.length; i += 280) out.push(t.slice(i, i + 300).trim())
    }
  }
  return out
}

// ---------------- Ask MyKeep (BM25 over passages) ----------------
export interface AskPassage { text: string; score: number }
export interface AskSource { noteId: string; title: string; score: number; passages: AskPassage[] }
export interface AskResult { question: string; answer: string[]; sources: AskSource[] }

interface IndexedPassage { noteId: string; text: string; tokens: string[]; titleTokens: Set<string> }

export function noteTitle(n: Note): string {
  return n.title.trim() || (n.body.trim().split('\n')[0] ?? '').slice(0, 60) || sortedChecklist(n)[0]?.text.slice(0, 60) || 'Untitled note'
}

/**
 * Answers [question] from the notes: ranks every passage with BM25 (title words count double),
 * returns the best passages as the answer, each traceable to its note, and the notes as sources.
 */
export function askMyKeep(notes: Note[], question: string, maxSources = 5, maxAnswer = 3): AskResult {
  const q = [...new Set(tokenize(question))]
  if (!q.length) return { question, answer: [], sources: [] }
  const passages: IndexedPassage[] = []
  for (const n of readableNotes(notes)) {
    const titleTokens = new Set(tokenize(n.title))
    const texts = splitPassages([n.body, ...sortedChecklist(n).map((c) => c.text), ...n.attachments.map((a) => `${a.caption} ${a.transcript}`.trim()), n.locationName ?? ''].join('\n'))
    if (!texts.length && n.title.trim()) texts.push(n.title.trim())
    for (const t of texts) passages.push({ noteId: n.id, text: t, tokens: tokenize(t), titleTokens })
  }
  if (!passages.length) return { question, answer: [], sources: [] }
  const df = new Map<string, number>()
  for (const p of passages) for (const t of new Set([...p.tokens, ...p.titleTokens])) df.set(t, (df.get(t) ?? 0) + 1)
  const N = passages.length
  const avgLen = passages.reduce((s, p) => s + p.tokens.length, 0) / N || 1
  const k1 = 1.2, b = 0.75
  const scored: { p: IndexedPassage; score: number }[] = []
  for (const p of passages) {
    const tf = new Map<string, number>()
    for (const t of p.tokens) tf.set(t, (tf.get(t) ?? 0) + 1)
    let score = 0
    let matched = 0
    for (const t of q) {
      const f = (tf.get(t) ?? 0) + (p.titleTokens.has(t) ? 1 : 0)
      if (!f) continue
      matched++
      const idf = Math.log(1 + (N - (df.get(t) ?? 0) + 0.5) / ((df.get(t) ?? 0) + 0.5))
      score += idf * (f * (k1 + 1)) / (f + k1 * (1 - b + b * p.tokens.length / avgLen))
    }
    // Passages that cover more of the question rank higher.
    if (score > 0) scored.push({ p, score: score * (0.5 + 0.5 * matched / q.length) })
  }
  scored.sort((a, b2) => b2.score - a.score)
  const byNote = new Map<string, AskSource>()
  const titles = new Map(notes.map((n) => [n.id, noteTitle(n)]))
  for (const { p, score } of scored) {
    let s = byNote.get(p.noteId)
    if (!s) {
      if (byNote.size >= maxSources) continue
      s = { noteId: p.noteId, title: titles.get(p.noteId) ?? 'Untitled note', score, passages: [] }
      byNote.set(p.noteId, s)
    }
    if (s.passages.length < 3 && !s.passages.some((x) => x.text === p.text)) s.passages.push({ text: p.text, score: round(score) })
  }
  const sources = [...byNote.values()].map((s) => ({ ...s, score: round(s.score) }))
  const answer = scored.filter((x) => byNote.has(x.p.noteId)).map((x) => x.p.text)
    .filter((t, i, a) => a.indexOf(t) === i).slice(0, maxAnswer)
  return { question, answer, sources }
}

const round = (x: number) => Math.round(x * 1000) / 1000

/** A prompt for the Gemini bridge: the question plus the cited passages, numbered like [1]. */
export function askGeminiPrompt(result: AskResult): string {
  const lines = [
    'Answer my question using only the notes below. Cite the notes you use like [1] or [2]. If the notes do not contain the answer, say so.',
    '',
    `Question: ${result.question.trim()}`,
    '',
  ]
  result.sources.forEach((s, i) => {
    lines.push(`[${i + 1}] ${s.title}`)
    for (const p of s.passages) lines.push(`- ${p.text}`)
    lines.push('')
  })
  return lines.join('\n').trim()
}

// ---------------- Related notes and tag suggestions ----------------
export interface RelatedNote { note: Note; score: number; reasons: string[] }

type Vec = Map<string, number>

function tfidfVectors(notes: Note[]): Map<string, Vec> {
  const toks = new Map(notes.map((n) => [n.id, tokenize(fullText(n))]))
  const df = new Map<string, number>()
  for (const ts of toks.values()) for (const t of new Set(ts)) df.set(t, (df.get(t) ?? 0) + 1)
  const N = notes.length
  const out = new Map<string, Vec>()
  for (const [id, ts] of toks) {
    const tf = new Map<string, number>()
    for (const t of ts) tf.set(t, (tf.get(t) ?? 0) + 1)
    const v: Vec = new Map()
    let norm = 0
    for (const [t, f] of tf) {
      const w = (1 + Math.log(f)) * Math.log(1 + N / (df.get(t) ?? 1))
      v.set(t, w)
      norm += w * w
    }
    norm = Math.sqrt(norm) || 1
    for (const [t, w] of v) v.set(t, w / norm)
    out.set(id, v)
  }
  return out
}

function cosine(a: Vec, b: Vec): number {
  const [s, l] = a.size < b.size ? [a, b] : [b, a]
  let dot = 0
  for (const [t, w] of s) { const o = l.get(t); if (o) dot += w * o }
  return dot
}

function topShared(a: Vec, b: Vec, n: number): string[] {
  const shared: [string, number][] = []
  for (const [t, w] of a) { const o = b.get(t); if (o) shared.push([t, w * o]) }
  return shared.sort((x, y) => y[1] - x[1] || (x[0] < y[0] ? -1 : 1)).slice(0, n).map((x) => x[0])
}

/**
 * Notes similar to [note]: TF-IDF cosine of their words, plus a bonus for each shared tag.
 * Notes it already links to are left out. Reasons name the shared tags and top shared words.
 */
export function relatedNotes(note: Note, notes: Note[], tags: Tag[] = [], limit = 5, minScore = 0.08): RelatedNote[] {
  const pool = readableNotes(notes).filter((n) => n.id !== note.id)
  if (!pool.length) return []
  const vecs = tfidfVectors([...pool, note])
  const mine = vecs.get(note.id)!
  const linked = new Set(extractLinkTargets([note.body, ...note.checklist.map((c) => c.text)].join('\n')).map((t) => resolveLink(t, notes)?.id).filter(Boolean))
  const tagName = new Map(tags.map((t) => [t.id, t.name]))
  const out: RelatedNote[] = []
  for (const o of pool) {
    if (linked.has(o.id)) continue
    const sharedTags = o.tagIds.filter((t) => note.tagIds.includes(t))
    const score = cosine(mine, vecs.get(o.id)!) + 0.15 * sharedTags.length
    if (score < minScore) continue
    const reasons = [
      ...sharedTags.map((t) => `#${tagName.get(t) ?? 'tag'}`),
      ...topShared(mine, vecs.get(o.id)!, 3),
    ]
    out.push({ note: o, score: round(score), reasons })
  }
  return out.sort((a, b) => b.score - a.score || b.note.updatedAt - a.note.updatedAt).slice(0, limit)
}

/** Tags used by the most similar notes that [note] doesn't have yet, best first. */
export function suggestTags(note: Note, notes: Note[], tags: Tag[], limit = 3): Tag[] {
  const related = relatedNotes(note, notes, tags, 8, 0.12)
  const score = new Map<string, number>()
  for (const r of related) for (const t of r.note.tagIds) if (!note.tagIds.includes(t)) score.set(t, (score.get(t) ?? 0) + r.score)
  // A tag whose name appears in the note is a strong hint too.
  const words = new Set(tokenize(fullText(note)))
  for (const t of tags) if (!note.tagIds.includes(t.id) && tokenize(t.name).some((w) => words.has(w))) score.set(t.id, (score.get(t.id) ?? 0) + 0.5)
  const byId = new Map(tags.map((t) => [t.id, t]))
  return [...score.entries()].filter(([id, s]) => byId.has(id) && s >= 0.2).sort((a, b) => b[1] - a[1]).slice(0, limit).map(([id]) => byId.get(id)!)
}

// ---------------- Entity extraction ----------------
export interface Entities {
  people: string[]
  places: string[]
  dates: string[]
  amounts: string[]
  emails: string[]
  phones: string[]
  links: string[]
  topics: string[]
}

const MONTH_RE = '(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)'
const DATE_RES = [
  /\b\d{4}-\d{2}-\d{2}\b/g,
  /\b\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4}\b/g,
  new RegExp(`\\b\\d{1,2}(?:st|nd|rd|th)?\\s+${MONTH_RE}\\.?(?:,?\\s+\\d{4})?\\b`, 'gi'),
  new RegExp(`\\b${MONTH_RE}\\.?\\s+\\d{1,2}(?:st|nd|rd|th)?(?:,?\\s+\\d{4})?\\b`, 'gi'),
  /\b(?:today|tomorrow|yesterday|tonight|(?:next|this|last)\s+(?:week|month|year|monday|tuesday|wednesday|thursday|friday|saturday|sunday))\b/gi,
]
const AMOUNT_RE = /(?:₹|rs\.?|inr|\$|usd|€|eur|£|gbp)\s?\d[\d,]*(?:\.\d{1,2})?|\b\d[\d,]*(?:\.\d{1,2})?\s?(?:₹|rs|inr|usd|eur|gbp|dollars|rupees|euros|pounds)\b/gi
const EMAIL_RE = /\b[\w.+-]+@[\w-]+(?:\.[\w-]+)+\b/g
const PHONE_RE = /(?:\+\d{1,3}[\s-]?)?(?:\(\d{2,5}\)[\s-]?)?\d{3,5}[\s-]?\d{3,4}[\s-]?\d{0,4}/g
const URL_RE = /\bhttps?:\/\/[^\s<>()]*[^\s<>().,;:!?'"]/gi
const MENTION_RE = /(?:^|[^\w@])@([\p{L}][\p{L}\p{N}_.-]*)/gu
const PLACE_RE = /\b(?:in|at|to|from|near|visit(?:ing)?)\s+((?:\p{Lu}[\p{L}'-]+)(?:\s+(?:\p{Lu}[\p{L}'-]+|of|de|la|del))*)/gu
const TITLE_NAME_RE = /\b(?:[Mm]rs?|[Mm]s|[Dd]r|[Pp]rof)\.?\s+(\p{Lu}[\p{L}'-]+(?:\s+\p{Lu}[\p{L}'-]+)?)/gu
const VERB_NAME_RE = /\b(?:with|met|call|called|email|emailed|ask|asked|tell|told|meet|meeting|from)\s+(\p{Lu}[\p{Ll}'-]+(?:\s+\p{Lu}[\p{Ll}'-]+)?)/gu
const NOT_NAMES = new Set(['monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday', 'sunday', 'january', 'february', 'march',
  'april', 'may', 'june', 'july', 'august', 'september', 'october', 'november', 'december', 'today', 'tomorrow', 'the', 'google', 'mykeep', 'dr', 'mr', 'mrs', 'ms', 'prof'])

function uniq(xs: string[], limit = 12): string[] {
  const seen = new Set<string>()
  const out: string[] = []
  for (const x of xs) {
    const t = x.trim().replace(/[.,;:]+$/, '')
    const k = t.toLowerCase()
    if (!t || seen.has(k)) continue
    seen.add(k)
    out.push(t)
    if (out.length >= limit) break
  }
  return out
}

/** People, places, dates, amounts, emails, phone numbers, links and topics mentioned in [text]. */
export function extractEntities(text: string, topicCount = 5): Entities {
  const all = (re: RegExp, g = 0) => [...text.matchAll(re)].map((m) => m[g] ?? '')
  const emails = uniq(all(EMAIL_RE))
  const links = uniq(all(URL_RE))
  const noUrls = text.replace(URL_RE, ' ; ').replace(EMAIL_RE, ' ; ')
  const dates = uniq(DATE_RES.flatMap((re) => [...noUrls.matchAll(re)].map((m) => m[0])))
  const amounts = uniq([...noUrls.matchAll(AMOUNT_RE)].map((m) => m[0]))
  const dateText = new Set(dates.map((d) => d.toLowerCase()))
  const phones = uniq([...noUrls.matchAll(PHONE_RE)].map((m) => m[0].trim())
    .filter((p) => p.replace(/\D/g, '').length >= 8 && p.replace(/\D/g, '').length <= 15 && !dateText.has(p.toLowerCase()) && !/^\d{4}-\d{2}-\d{2}$/.test(p)))
  const people = uniq([
    ...[...noUrls.matchAll(MENTION_RE)].map((m) => m[1]),
    ...[...noUrls.matchAll(TITLE_NAME_RE)].map((m) => m[1]),
    ...[...noUrls.matchAll(VERB_NAME_RE)].map((m) => m[1]),
  ].filter((p) => !NOT_NAMES.has(p.toLowerCase().split(/\s+/)[0])))
  const peopleSet = new Set(people.map((p) => p.toLowerCase()))
  const places = uniq([...noUrls.matchAll(PLACE_RE)].map((m) => m[1])
    .filter((p) => !NOT_NAMES.has(p.toLowerCase().split(/\s+/)[0]) && !peopleSet.has(p.toLowerCase())))
  // Topics: the most frequent meaningful words (4+ letters).
  const freq = new Map<string, number>()
  for (const t of tokenize(noUrls)) if (t.length >= 4 && !/^\d+$/.test(t)) freq.set(t, (freq.get(t) ?? 0) + 1)
  const topics = [...freq.entries()].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).slice(0, topicCount).map(([t]) => t)
  return { people, places, dates, amounts, emails, phones, links, topics }
}

// ---------------- Knowledge graph ----------------
export interface GraphNode { id: string; title: string; x: number; y: number; degree: number; colorKey: string }
export interface GraphEdge { from: string; to: string; kind: 'link' | 'similar' | 'tag'; weight: number }
export interface Graph { nodes: GraphNode[]; edges: GraphEdge[] }

/**
 * Notes and how they connect: [[links]] (and so backlinks), the two strongest similarities per
 * note, and shared tags. Laid out with a small deterministic force simulation in a 1000×1000 box.
 */
export function buildGraph(notes: Note[], opts: { similar?: boolean; tags?: boolean; maxNodes?: number } = {}): Graph {
  const { similar = true, tags = true, maxNodes = 150 } = opts
  const pool = readableNotes(notes).filter((n) => !n.isArchived && n.sourceFingerprint !== HABIT_FINGERPRINT && n.sourceFingerprint !== CLIPBOARD_FINGERPRINT).sort((a, b) => b.updatedAt - a.updatedAt).slice(0, maxNodes)
  const ids = new Set(pool.map((n) => n.id))
  const edges = new Map<string, GraphEdge>()
  const add = (a: string, b: string, kind: GraphEdge['kind'], weight: number) => {
    if (a === b) return
    const [x, y] = a < b ? [a, b] : [b, a]
    const key = `${x}|${y}`
    const prev = edges.get(key)
    if (!prev || rank(kind) > rank(prev.kind)) edges.set(key, { from: x, to: y, kind, weight: round(Math.max(weight, prev?.weight ?? 0)) })
  }
  for (const n of pool) {
    for (const t of extractLinkTargets([n.body, ...n.checklist.map((c) => c.text)].join('\n'))) {
      const target = resolveLink(t, pool)
      if (target && ids.has(target.id)) add(n.id, target.id, 'link', 1)
    }
  }
  if (tags) {
    const byTag = new Map<string, string[]>()
    for (const n of pool) for (const t of n.tagIds) byTag.set(t, [...(byTag.get(t) ?? []), n.id])
    for (const members of byTag.values()) {
      if (members.length > 12) continue // a tag on everything says little
      for (let i = 0; i < members.length; i++) for (let j = i + 1; j < members.length; j++) add(members[i], members[j], 'tag', 0.4)
    }
  }
  if (similar && pool.length > 1) {
    const vecs = tfidfVectors(pool)
    for (const n of pool) {
      const best = pool.filter((o) => o.id !== n.id).map((o) => ({ o, s: cosine(vecs.get(n.id)!, vecs.get(o.id)!) }))
        .filter((x) => x.s >= 0.2).sort((a, b) => b.s - a.s).slice(0, 2)
      for (const { o, s } of best) add(n.id, o.id, 'similar', s)
    }
  }
  const edgeList = [...edges.values()].sort((a, b) => (a.from + a.to < b.from + b.to ? -1 : 1))
  const degree = new Map<string, number>()
  for (const e of edgeList) { degree.set(e.from, (degree.get(e.from) ?? 0) + 1); degree.set(e.to, (degree.get(e.to) ?? 0) + 1) }
  const pos = layout(pool.map((n) => n.id), edgeList)
  return {
    nodes: pool.map((n) => ({ id: n.id, title: noteTitle(n), x: pos.get(n.id)![0], y: pos.get(n.id)![1], degree: degree.get(n.id) ?? 0, colorKey: n.colorKey })),
    edges: edgeList,
  }
}

const rank = (k: GraphEdge['kind']) => (k === 'link' ? 3 : k === 'similar' ? 2 : 1)

/** Fruchterman–Reingold layout with fixed starting points on a spiral, so it looks the same every time. */
export function layout(ids: string[], edges: GraphEdge[], size = 1000, iterations = 120): Map<string, [number, number]> {
  const n = ids.length
  const pos = ids.map((_, i) => {
    const a = i * 2.399963 // golden angle
    const r = (size / 2.4) * Math.sqrt((i + 0.5) / Math.max(1, n))
    return [size / 2 + r * Math.cos(a), size / 2 + r * Math.sin(a)]
  })
  const index = new Map(ids.map((id, i) => [id, i]))
  const k = Math.sqrt((size * size) / Math.max(1, n)) * 0.6
  let temp = size / 10
  for (let it = 0; it < iterations && n > 1; it++) {
    const disp = ids.map(() => [0, 0])
    for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) {
      const dx = pos[i][0] - pos[j][0], dy = pos[i][1] - pos[j][1]
      const d = Math.max(0.01, Math.hypot(dx, dy))
      const f = (k * k) / d
      disp[i][0] += (dx / d) * f; disp[i][1] += (dy / d) * f
      disp[j][0] -= (dx / d) * f; disp[j][1] -= (dy / d) * f
    }
    for (const e of edges) {
      const i = index.get(e.from)!, j = index.get(e.to)!
      const dx = pos[i][0] - pos[j][0], dy = pos[i][1] - pos[j][1]
      const d = Math.max(0.01, Math.hypot(dx, dy))
      const f = ((d * d) / k) * (e.kind === 'link' ? 1 : 0.5)
      disp[i][0] -= (dx / d) * f; disp[i][1] -= (dy / d) * f
      disp[j][0] += (dx / d) * f; disp[j][1] += (dy / d) * f
    }
    for (let i = 0; i < n; i++) {
      // A gentle pull to the centre keeps unconnected notes on screen.
      disp[i][0] += (size / 2 - pos[i][0]) * 0.02 * k / 10
      disp[i][1] += (size / 2 - pos[i][1]) * 0.02 * k / 10
      const d = Math.max(0.01, Math.hypot(disp[i][0], disp[i][1]))
      const step = Math.min(d, temp)
      pos[i][0] = Math.min(size - 20, Math.max(20, pos[i][0] + (disp[i][0] / d) * step))
      pos[i][1] = Math.min(size - 20, Math.max(20, pos[i][1] + (disp[i][1] / d) * step))
    }
    temp *= 0.96
  }
  return new Map(ids.map((id, i) => [id, [Math.round(pos[i][0]), Math.round(pos[i][1])]]))
}

// ---------------- Search ----------------
export interface ParsedSearch { terms: string[]; phrases: string[]; everywhere: boolean; text: string }

/** `"exact phrase"` must appear as written; `in:all` (or `in:everywhere`) also searches Archive and Trash. */
export function parseSearch(query: string): ParsedSearch {
  const phrases: string[] = []
  let everywhere = false
  const rest = query.replace(/"([^"]+)"/g, (_, p: string) => { if (p.trim()) phrases.push(p.trim().toLowerCase()); return ' ' })
    .replace(/(^|\s)in:(all|everywhere)\b/gi, () => { everywhere = true; return ' ' })
  const terms = rest.toLowerCase().split(/\s+/).map((t) => t.replace(/"/g, '')).filter(Boolean)
  return { terms, phrases, everywhere, text: query.trim() }
}

/** True when every word and every quoted phrase is in the note (words match anywhere, phrases exactly). */
export function matchesSearch(n: Note, s: ParsedSearch, extra = ''): boolean {
  if (!s.terms.length && !s.phrases.length) return true
  const hay = (fullText(n) + '\n' + extra).toLowerCase()
  const flat = hay.replace(/\s+/g, ' ')
  return s.terms.every((t) => hay.includes(t)) && s.phrases.every((p) => flat.includes(p.replace(/\s+/g, ' ')))
}

/** Adds [query] to the front of the recent-search list (no duplicates, at most [max]). */
export function pushRecentSearch(recent: string[], query: string, max = 10): string[] {
  const q = query.trim()
  if (q.length < 2) return recent
  return [q, ...recent.filter((r) => r.toLowerCase() !== q.toLowerCase())].slice(0, max)
}

export interface SearchSuggestion { kind: 'recent' | 'tag' | 'title' | 'word'; text: string }

/** Suggestions while typing: matching recent searches, tags, note titles and words from notes. */
export function searchSuggestions(query: string, notes: Note[], tags: Tag[], recent: string[], limit = 8): SearchSuggestion[] {
  const q = query.trim().toLowerCase()
  const out: SearchSuggestion[] = []
  const seen = new Set<string>()
  const push = (kind: SearchSuggestion['kind'], text: string) => {
    const k = text.toLowerCase()
    if (seen.has(k) || k === q || out.length >= limit) return
    seen.add(k)
    out.push({ kind, text })
  }
  for (const r of recent) if (!q || r.toLowerCase().startsWith(q) || r.toLowerCase().includes(` ${q}`)) push('recent', r)
  if (!q) return out
  for (const t of tags) if (t.name.toLowerCase().startsWith(q)) push('tag', t.name)
  const readable = readableNotes(notes)
  for (const n of [...readable].sort((a, b) => b.updatedAt - a.updatedAt)) {
    const t = n.title.trim()
    if (t && t.toLowerCase().split(/\s+/).some((w) => w.startsWith(q))) push('title', t)
  }
  const last = q.split(/\s+/).pop() ?? ''
  if (last.length >= 2) {
    const freq = new Map<string, number>()
    for (const n of readable) for (const w of fullText(n).toLowerCase().split(/[^\p{L}\p{N}]+/u)) if (w.length > last.length && w.startsWith(last)) freq.set(w, (freq.get(w) ?? 0) + 1)
    const prefix = q.slice(0, q.length - last.length)
    for (const [w] of [...freq.entries()].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1))) push('word', prefix + w)
  }
  return out
}

// ---------------- Receipts ----------------
export interface Receipt { merchant: string; date: string | null; total: string | null; currency: string | null }

const RECEIPT_WORD = /\b(total|subtotal|sub-total|amount due|grand total|tax|gst|vat|cgst|sgst|invoice|receipt|bill no|cash|change|card|qty|paid)\b/i
const RECEIPT_WORDS = /\b(total|subtotal|sub-total|amount due|grand total|tax|gst|vat|cgst|sgst|invoice|receipt|bill no|cash|change|card|qty|paid)\b/gi
const MONEY_RE = /(₹|rs\.?|inr|\$|usd|€|eur|£|gbp)?\s?(\d{1,3}(?:[,\s]\d{3})+(?:\.\d{2})|\d+\.\d{2}|\d+)\b/gi

/**
 * Reads recognised text that looks like a receipt (two or more receipt words and an amount):
 * merchant from the first line with letters, the first date, and the total from a "total" line
 * (the largest amount when there is none).
 */
export function parseReceipt(text: string): Receipt | null {
  const hits = new Set([...text.matchAll(RECEIPT_WORDS)].map((m) => m[1].toLowerCase()))
  if (hits.size < 2) return null
  const lines = text.split('\n').map((l) => l.trim()).filter(Boolean)
  const merchant = lines.find((l) => /\p{L}{3}/u.test(l) && !RECEIPT_WORD.test(l) && !/^\d/.test(l))?.slice(0, 60) ?? ''
  let date: string | null = null
  for (const re of DATE_RES.slice(0, 4)) { re.lastIndex = 0; const m = re.exec(text); if (m) { date = m[0]; break } }
  const amountsIn = (l: string) => [...l.matchAll(MONEY_RE)].map((m) => ({ cur: m[1] ?? null, value: parseFloat(m[2].replace(/[,\s]/g, '')), raw: m[2] }))
    .filter((a) => !isNaN(a.value) && (a.raw.includes('.') || a.cur))
  let best: { cur: string | null; value: number; raw: string } | null = null
  for (const l of lines) {
    if (!/\b(grand total|total|amount due|amount payable|net amount|balance due)\b/i.test(l) || /\bsub-?total\b/i.test(l)) continue
    const a = amountsIn(l).pop()
    if (a && (!best || a.value >= best.value)) best = a
  }
  if (!best) for (const l of lines) for (const a of amountsIn(l)) if (!best || a.value > best.value) best = a
  if (!best) return null
  const cur = (best.cur ?? [...text.matchAll(MONEY_RE)].find((m) => m[1])?.[1] ?? null)
  const currency = cur ? normalizeCurrency(cur) : null
  return { merchant, date, total: best.value.toFixed(2), currency }
}

function normalizeCurrency(c: string): string {
  const k = c.toLowerCase().replace('.', '')
  return k === 'rs' || k === 'inr' || k === '₹' ? '₹' : k === 'usd' || k === '$' ? '$' : k === 'eur' || k === '€' ? '€' : k === 'gbp' || k === '£' ? '£' : c
}

export function receiptTitle(r: Receipt): string {
  return [r.merchant || 'Receipt', r.total ? `${r.currency ?? ''}${r.total}` : '', r.date ?? ''].filter(Boolean).join(' · ')
}

// ---------------- Dates ----------------
const pad = (n: number) => String(n).padStart(2, '0')
export const dayKey = (ms: number) => { const d = new Date(ms); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}` }
const DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat']
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
function addDays(ms: number, days: number): number { const d = new Date(ms); d.setDate(d.getDate() + days); return d.getTime() }
function startOfDayMs(ms: number): number { const d = new Date(ms); d.setHours(0, 0, 0, 0); return d.getTime() }

// ---------------- Habits ----------------
export const HABIT_FINGERPRINT = 'habit'
export const isHabit = (n: Note) => n.sourceFingerprint === HABIT_FINGERPRINT && !n.isTrashed

/** Days a habit was done, read from its body: one `YYYY-MM-DD` per line (anything else is ignored). */
export function habitDays(n: Note): Set<string> {
  return new Set([...n.body.matchAll(/^\s*(?:[-*✓]\s*)?(\d{4}-\d{2}-\d{2})\b/gm)].map((m) => m[1]))
}

/** The body with [key] ticked or unticked, newest first. */
export function toggleHabitDay(body: string, key: string): string {
  const days = new Set([...body.matchAll(/^\s*(?:[-*✓]\s*)?(\d{4}-\d{2}-\d{2})\b/gm)].map((m) => m[1]))
  if (days.has(key)) days.delete(key); else days.add(key)
  const notes = body.split('\n').filter((l) => l.trim() && !/^\s*(?:[-*✓]\s*)?\d{4}-\d{2}-\d{2}\b/.test(l))
  return [...notes, ...[...days].sort().reverse().map((d) => `✓ ${d}`)].join('\n')
}

export interface HabitStats { current: number; longest: number; doneToday: boolean; last30: number }

export function habitStats(days: Set<string>, now = Date.now()): HabitStats {
  const today = dayKey(now)
  let current = 0
  // A streak still counts when today isn't ticked yet but yesterday was.
  let cursor = days.has(today) ? now : addDays(now, -1)
  while (days.has(dayKey(cursor))) { current++; cursor = addDays(cursor, -1) }
  const sorted = [...days].sort()
  let longest = 0, run = 0, prev: string | null = null
  for (const d of sorted) {
    const [y, m, dd] = d.split('-').map(Number)
    run = prev && dayKey(addDays(new Date(y, m - 1, dd, 12).getTime(), -1)) === prev ? run + 1 : 1
    longest = Math.max(longest, run)
    prev = d
  }
  let last30 = 0
  for (let i = 0; i < 30; i++) if (days.has(dayKey(addDays(now, -i)))) last30++
  return { current, longest, doneToday: days.has(today), last30 }
}

/** Day keys for a grid of [weeks] columns ending this week (Monday first), oldest first. */
export function habitGrid(weeks = 12, now = Date.now()): string[][] {
  const d = new Date(startOfDayMs(now))
  const mondayOffset = (d.getDay() + 6) % 7
  const start = addDays(d.getTime(), -mondayOffset - (weeks - 1) * 7)
  return Array.from({ length: weeks }, (_, w) => Array.from({ length: 7 }, (_, i) => dayKey(addDays(start, w * 7 + i))))
}

// ---------------- Journal ----------------
export const journalKey = (now = Date.now()) => `journal:${dayKey(now)}`
export const isJournal = (n: Note) => !!n.sourceFingerprint?.startsWith('journal:')
export function journalTitle(now = Date.now()): string {
  const d = new Date(now)
  return `Journal · ${DAYS[d.getDay()]}, ${d.getDate()} ${MONTHS[d.getMonth()]} ${d.getFullYear()}`
}
const PROMPTS = [
  'What went well today?', 'What is on your mind?', 'What did you learn today?', 'What are you grateful for?',
  'What would make tomorrow great?', 'Who did you talk to today, and what stood out?', 'What drained or energised you today?',
]
/** The same prompt all day, a different one each day. */
export function journalPrompt(now = Date.now()): string {
  const d = new Date(now)
  const dayNumber = Math.floor(Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / 86_400_000)
  return PROMPTS[((dayNumber % PROMPTS.length) + PROMPTS.length) % PROMPTS.length]
}
export function findJournal(notes: Note[], now = Date.now()): Note | null {
  return notes.find((n) => n.sourceFingerprint === journalKey(now) && !n.isTrashed) ?? null
}

// ---------------- Random and resurfaced notes ----------------
function hash32(s: string): number {
  let h = 0x811c9dc5
  for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 0x01000193) }
  return h >>> 0
}

const discoverable = (notes: Note[]) => readableNotes(notes).filter((n) => !isHabit(n) && fullText(n).trim().length > 0)

/** Any readable note other than [excludeId]; [rand] in [0, 1). */
export function randomNote(notes: Note[], rand = Math.random(), excludeId: string | null = null): Note | null {
  const pool = discoverable(notes).filter((n) => n.id !== excludeId)
  return pool.length ? pool[Math.floor(rand * pool.length) % pool.length] : null
}

/** One note older than 30 days not opened in the last week, the same all day and different each day. */
export function resurfacedNote(notes: Note[], now = Date.now()): Note | null {
  const cutoff = now - 30 * 86_400_000
  const recent = now - 7 * 86_400_000
  const pool = discoverable(notes).filter((n) => n.createdAt < cutoff && n.lastOpenedAt < recent && !n.sourceFingerprint?.startsWith('daily:'))
    .sort((a, b) => (a.id < b.id ? -1 : 1))
  return pool.length ? pool[hash32(dayKey(now)) % pool.length] : null
}

// ---------------- Follow-up reminders ----------------
export interface FollowUpOption { id: string; label: string; at: number }

/** Follow up in 3 days, 1 week or 2 weeks, at 9 am. */
export function followUpOptions(now = Date.now()): FollowUpOption[] {
  const at9 = (days: number) => { const d = new Date(addDays(now, days)); d.setHours(9, 0, 0, 0); return d.getTime() }
  return [
    { id: '3d', label: 'Follow up in 3 days', at: at9(3) },
    { id: '1w', label: 'Follow up in 1 week', at: at9(7) },
    { id: '2w', label: 'Follow up in 2 weeks', at: at9(14) },
  ]
}

// ---------------- Statistics ----------------
export interface NoteStats {
  total: number
  checklists: number
  archived: number
  words: number
  attachments: number
  createdThisMonth: number
  /** Last 12 months, oldest first. */
  perMonth: { label: string; count: number }[]
  /** Notes created or edited per weekday, Monday first. */
  perWeekday: { label: string; count: number }[]
  topTags: { name: string; count: number }[]
  currentStreak: number
  longestStreak: number
  activeDays: number
}

/** Activity statistics over non-trashed notes (private notes are counted but not read). */
export function noteStats(notes: Note[], tags: Tag[], now = Date.now()): NoteStats {
  const live = notes.filter((n) => !n.isTrashed)
  const readable = live.filter((n) => !isPrivate(n))
  const d = new Date(now)
  const perMonth = Array.from({ length: 12 }, (_, i) => {
    const m = new Date(d.getFullYear(), d.getMonth() - 11 + i, 1)
    return { label: `${MONTHS[m.getMonth()]} ${String(m.getFullYear()).slice(2)}`, key: m.getFullYear() * 12 + m.getMonth(), count: 0 }
  })
  const weekday = [0, 0, 0, 0, 0, 0, 0]
  const days = new Set<string>()
  for (const n of live) {
    const c = new Date(n.createdAt)
    const slot = perMonth.find((p) => p.key === c.getFullYear() * 12 + c.getMonth())
    if (slot) slot.count++
    for (const t of new Set([n.createdAt, n.updatedAt])) {
      if (t <= 0) continue
      weekday[(new Date(t).getDay() + 6) % 7]++
      days.add(dayKey(t))
    }
  }
  const tagCount = new Map<string, number>()
  for (const n of live) for (const t of n.tagIds) tagCount.set(t, (tagCount.get(t) ?? 0) + 1)
  const tagName = new Map(tags.map((t) => [t.id, t.name]))
  const streak = habitStats(days, now)
  const monthStart = new Date(d.getFullYear(), d.getMonth(), 1).getTime()
  return {
    total: live.filter((n) => !n.isArchived).length,
    checklists: live.filter((n) => n.noteType === 'CHECKLIST').length,
    archived: live.filter((n) => n.isArchived).length,
    words: readable.reduce((s, n) => s + (fullText(n).match(/\S+/g)?.length ?? 0), 0),
    attachments: live.reduce((s, n) => s + n.attachments.length, 0),
    createdThisMonth: live.filter((n) => n.createdAt >= monthStart).length,
    perMonth: perMonth.map(({ label, count }) => ({ label, count })),
    perWeekday: ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'].map((label, i) => ({ label, count: weekday[i] })),
    topTags: [...tagCount.entries()].filter(([id]) => tagName.has(id)).sort((a, b) => b[1] - a[1]).slice(0, 5).map(([id, count]) => ({ name: tagName.get(id)!, count })),
    currentStreak: streak.current,
    longestStreak: streak.longest,
    activeDays: days.size,
  }
}

// ---------------- Daily summary and dashboard ----------------
export interface DailySummary {
  dueToday: Note[]
  overdue: Note[]
  openTasks: { note: Note; text: string }[]
  habitsLeft: Note[]
}

/** What today holds: reminders due today, overdue ones, open daily-note items and habits not ticked yet. */
export function dailySummary(notes: Note[], now = Date.now()): DailySummary {
  const live = notes.filter((n) => !n.isTrashed && !n.isArchived)
  const start = startOfDayMs(now)
  const end = addDays(start, 1)
  const due = live.filter((n) => n.reminderTimeMillis != null && n.doneAt == null)
  const todayDaily = live.find((n) => n.sourceFingerprint === `daily:${dayKey(now)}`)
  return {
    dueToday: due.filter((n) => n.reminderTimeMillis! >= start && n.reminderTimeMillis! < end).sort((a, b) => a.reminderTimeMillis! - b.reminderTimeMillis!),
    overdue: due.filter((n) => n.reminderTimeMillis! < start).sort((a, b) => b.reminderTimeMillis! - a.reminderTimeMillis!).slice(0, 10),
    openTasks: todayDaily ? sortedChecklist(todayDaily).filter((c) => !c.isChecked && c.text.trim()).map((c) => ({ note: todayDaily, text: c.text })) : [],
    habitsLeft: live.filter((n) => isHabit(n) && !habitDays(n).has(dayKey(now))),
  }
}

export const DASHBOARD_CARDS = ['today', 'habits', 'journal', 'resurfaced', 'stats', 'recent', 'pinned'] as const
export type DashboardCard = (typeof DASHBOARD_CARDS)[number]
export const DASHBOARD_LABELS: Record<DashboardCard, string> = {
  today: 'Today', habits: 'Habits', journal: 'Journal', resurfaced: 'From your notes', stats: 'Statistics', recent: 'Recently edited', pinned: 'Pinned',
}

/** The saved card order, with unknown cards dropped and new cards appended. */
export function normalizeDashboard(saved: string[] | null | undefined): DashboardCard[] {
  const known = (saved ?? []).filter((c): c is DashboardCard => (DASHBOARD_CARDS as readonly string[]).includes(c))
  return saved == null ? [...DASHBOARD_CARDS] : [...new Set(known)]
}

export function moveCard(cards: DashboardCard[], card: DashboardCard, delta: number): DashboardCard[] {
  const i = cards.indexOf(card)
  const j = i + delta
  if (i < 0 || j < 0 || j >= cards.length) return cards
  const out = [...cards]
  ;[out[i], out[j]] = [out[j], out[i]]
  return out
}

// ---------------- Covers ----------------
export const COVER_GRADIENTS: Record<string, [string, string]> = {
  sunrise: ['#F6D365', '#FDA085'],
  ocean: ['#89F7FE', '#66A6FF'],
  forest: ['#A8E063', '#56AB2F'],
  dusk: ['#C471F5', '#FA71CD'],
  slate: ['#BDC3C7', '#2C3E50'],
  sand: ['#E6DADA', '#D3B88C'],
}

/** A cover is kept in the note's colorKey-independent `coverKey`: `img:<attachment id>` or `grad:<name>`. */
export type Cover = { kind: 'image'; attachmentId: string } | { kind: 'gradient'; name: string; colors: [string, string] } | null
export function parseCover(raw: string | null | undefined, note?: Note): Cover {
  if (!raw) return null
  if (raw.startsWith('img:')) {
    const id = raw.slice(4)
    if (note && !note.attachments.some((a) => a.id === id)) return null
    return { kind: 'image', attachmentId: id }
  }
  if (raw.startsWith('grad:') && COVER_GRADIENTS[raw.slice(5)]) return { kind: 'gradient', name: raw.slice(5), colors: COVER_GRADIENTS[raw.slice(5)] }
  return null
}

// ---------------- Custom order ----------------
/** Sort key between two neighbours, so moving one note changes only that note. */
export function orderBetween(before: number | null, after: number | null): number {
  if (before == null && after == null) return 0
  if (before == null) return after! - 1
  if (after == null) return before + 1
  return (before + after) / 2
}

// ---------------- Cross-device clipboard ----------------
export const CLIPBOARD_FINGERPRINT = 'clipboard'
export const CLIP_SEPARATOR = '\n\n---\n\n'

/** The clipboard note body with [text] added on top, keeping the newest [max] clips. */
export function addClip(body: string, text: string, device: string, now = Date.now(), max = 20): string {
  const clips = body.split(CLIP_SEPARATOR).filter((c) => c.trim())
  const d = new Date(now)
  const head = `From ${device} · ${dayKey(now)} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  return [`${head}\n${text.trim()}`, ...clips].slice(0, max).join(CLIP_SEPARATOR)
}

/** The newest clip: its header line and text. */
export function latestClip(body: string): { header: string; text: string } | null {
  const first = body.split(CLIP_SEPARATOR).find((c) => c.trim())
  if (!first) return null
  const [header, ...rest] = first.split('\n')
  return { header, text: rest.join('\n').trim() }
}

// ---------------- Map ----------------
export const TILE_SIZE = 256

/** Web-Mercator world pixel of a point at [zoom] (the OpenStreetMap tile scheme). */
export function project(lat: number, lng: number, zoom: number): [number, number] {
  const scale = TILE_SIZE * 2 ** zoom
  const s = Math.sin((Math.max(-85, Math.min(85, lat)) * Math.PI) / 180)
  return [((lng + 180) / 360) * scale, (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * scale]
}

export interface MapPoint { id: string; lat: number; lng: number; title: string }

/** Notes with coordinates, as map points. */
export function mapPoints(notes: Note[]): MapPoint[] {
  return readableNotes(notes).filter((n) => n.locationLat != null && n.locationLng != null && !(n.locationLat === 0 && n.locationLng === 0))
    .map((n) => ({ id: n.id, lat: n.locationLat!, lng: n.locationLng!, title: noteTitle(n) }))
}

/** The highest zoom (up to [maxZoom]) at which every point fits in width×height with [padding], and the centre in world pixels at that zoom. */
export function fitMap(points: { lat: number; lng: number }[], width: number, height: number, padding = 40, maxZoom = 16): { zoom: number; cx: number; cy: number } {
  if (!points.length) return { zoom: 2, cx: TILE_SIZE * 2, cy: TILE_SIZE * 2 }
  for (let z = maxZoom; z >= 1; z--) {
    const px = points.map((p) => project(p.lat, p.lng, z))
    const xs = px.map((p) => p[0]), ys = px.map((p) => p[1])
    const w = Math.max(...xs) - Math.min(...xs), h = Math.max(...ys) - Math.min(...ys)
    if (w <= width - 2 * padding && h <= height - 2 * padding) return { zoom: z, cx: (Math.max(...xs) + Math.min(...xs)) / 2, cy: (Math.max(...ys) + Math.min(...ys)) / 2 }
  }
  const p = project(points[0].lat, points[0].lng, 1)
  return { zoom: 1, cx: p[0], cy: p[1] }
}

/** Tiles needed to cover a width×height view centred on (cx, cy) world pixels at [zoom]. */
export function visibleTiles(zoom: number, cx: number, cy: number, width: number, height: number): { x: number; y: number; left: number; top: number; url: string }[] {
  const n = 2 ** zoom
  const x0 = Math.floor((cx - width / 2) / TILE_SIZE), x1 = Math.ceil((cx + width / 2) / TILE_SIZE) - 1
  const y0 = Math.max(0, Math.floor((cy - height / 2) / TILE_SIZE)), y1 = Math.min(n - 1, Math.ceil((cy + height / 2) / TILE_SIZE) - 1)
  const out = []
  for (let x = x0; x <= x1; x++) for (let y = y0; y <= y1; y++) {
    const wx = ((x % n) + n) % n
    out.push({ x, y, left: Math.round(x * TILE_SIZE - (cx - width / 2)), top: Math.round(y * TILE_SIZE - (cy - height / 2)), url: `https://tile.openstreetmap.org/${zoom}/${wx}/${y}.png` })
  }
  return out
}
