// AI tools that work across all notes (the assistant's Tools button): a weekly digest, a plan for
// today, tidy-up suggestions, expenses from receipts, a grocery list from recipes, a trip plan,
// memory lane, goals, contacts, smart search, titles and colours. Each tool gathers the notes it
// needs here (never locked ones), asks the model once for a JSON answer and shows it first:
// nothing changes until the user saves a note or approves a suggestion. Same tools, prompts and
// JSON on Android (AiWorkflows.kt).
import { isPrivate, NOTE_COLORS, sortedChecklist, type Note } from '../model'
import { fullText } from '../domain/insights'
import { classifyAisle } from '../domain/notes'
import { callModel, type AiConfig } from './providers'
import { parsePresetResult, RESULT_FORMAT, type PresetResult } from './presets'
import { localIso, parseLocalTime, rememberBefore, runTool, type NotesPort, type TurnEffects } from './tools'

export type WorkflowId = 'digest' | 'briefing' | 'memory' | 'goals' | 'tidy' | 'titles' | 'colors' | 'search' | 'expenses' | 'grocery' | 'trip' | 'contacts'
export type WorkflowGroup = 'Plan & reflect' | 'Tidy up' | 'Collect'
export const WORKFLOW_GROUPS: WorkflowGroup[] = ['Plan & reflect', 'Tidy up', 'Collect']

export interface Workflow {
  id: WorkflowId
  group: WorkflowGroup
  label: string
  hint: string
  icon: string
  /** What the answer becomes: a note to save, suggestions to approve, or notes to open. */
  output: 'note' | 'suggestions' | 'results'
  /** The user picks the notes to use first, from the likeliest ones. */
  pick?: boolean
  /** The user types something first (smart search). */
  input?: string
  instruction: string
}

export const WORKFLOWS: Workflow[] = [
  { id: 'digest', group: 'Plan & reflect', icon: 'journal', output: 'note', label: 'Weekly digest', hint: 'What you wrote, open to-dos, dates ahead and loose ends',
    instruction: 'Write the user\'s weekly digest from the notes below (written or changed in the last 7 days, notes with open to-dos, and upcoming reminders). In "text" use these sections: "## This week" (what they wrote about, grouped by theme, 3 to 8 bullets naming the notes), "## Open to-dos" (the most important unticked items, with their note), "## Coming up" (dates and reminders in the next 14 days, soonest first), "## Loose ends" (things started but not finished, questions left open). Skip a section that would be empty. Put "Weekly digest · <date range>" in "title".' },
  { id: 'briefing', group: 'Plan & reflect', icon: 'sunny', output: 'note', label: 'Plan my day', hint: 'Today\'s reminders and to-dos as a short plan',
    instruction: 'Turn today\'s reminders, overdue items and open checklists below into a short, realistic plan for today. In "text": one encouraging line, then "## Plan" with time-ordered "- " bullets (fixed-time reminders at their times; fit the most important to-dos around them; at most 8 bullets), then "## If there\'s time" (up to 5 smaller to-dos). Put the plan\'s to-dos, in order, in "items" too. Put "Plan for <weekday date>" in "title".' },
  { id: 'memory', group: 'Plan & reflect', icon: 'history', output: 'note', label: 'Memory lane', hint: 'On this day in past years, with a short recap',
    instruction: 'These notes were written on this day (or within a few days of it) in past years. Write a warm, short recap in "text": for each year, "### <N> years ago" and two or three lines on what the user was doing, planning or thinking, naming the notes. End with one line that connects then and now if one fits. Put "On this day" in "title".' },
  { id: 'goals', group: 'Plan & reflect', icon: 'habit', output: 'note', label: 'Goal tracker', hint: 'Goals and habits in your notes, week by week',
    instruction: 'Find the goals and habits in the notes below (things the user wants to do regularly or achieve). In "text" write "## Goals" as a Markdown table with the columns Goal, Last 4 weeks (one mark per week, oldest first: ✅ done, ➖ some, ❌ none, from ticked items, dates and notes written that week) and Trend; then "## Wins" and "## Nudges" (2 to 4 bullets each, kind and specific). Base everything on the notes and say when there is too little to tell. Put "Goals · week of <date>" in "title".' },
  { id: 'tidy', group: 'Tidy up', icon: 'duplicates', output: 'suggestions', label: 'Tidy-up assistant', hint: 'Duplicates, stale notes and messy tags; you approve each',
    instruction: 'Suggest how to tidy these notes. In "suggestions" give up to 15 of the clearest cases, each one of: {"action":"merge","ids":[the ids, the one to keep first],"reason":...} for notes that repeat each other; {"action":"archive","ids":[...],"reason":...} for notes that are done, out of date or not touched in a long time; {"action":"retag","ids":[...],"from":"old tag","value":"better tag","reason":...} for messy, misspelled or duplicate tags; {"action":"tag","ids":[...],"value":"tag","reason":...} for untagged notes that clearly belong under an existing tag. Never suggest deleting. Keep each reason under 15 words. If everything looks tidy, say so in "message".' },
  { id: 'titles', group: 'Tidy up', icon: 'edit', output: 'suggestions', label: 'Auto-titles', hint: 'Names untitled notes from what they say',
    instruction: 'These notes have no title. For each, suggest a short, specific title (2 to 6 words, in the note\'s language) as {"action":"title","ids":[id],"value":"title","reason":"a few words on why"} in "suggestions". Skip notes too empty to name.' },
  { id: 'colors', group: 'Tidy up', icon: 'palette', output: 'suggestions', label: 'Auto-colour & label', hint: 'Colours and tags notes by topic',
    instruction: 'Sort these notes by topic (such as finance, health, travel, work, home, family, shopping, food, ideas). For each note whose topic is clear give {"action":"label","ids":[id],"value":"tag","color":"colour","reason":"the topic"} in "suggestions". Use one tag per topic, preferring the user\'s existing tags: {tags}. Give every note of a topic the same colour, from: {colors}. Skip notes whose topic is unclear.' },
  { id: 'search', group: 'Tidy up', icon: 'search', output: 'results', label: 'Smart search', hint: '"notes from last March about the car"', input: 'What are you looking for?',
    instruction: 'Turn the user\'s search into filters for their notes. Put them in "filters": {"words": [words to look for, with synonyms and translations, each a single word], "from": "YYYY-MM-DD" or null, "to": "YYYY-MM-DD" or null (dates the note was written or changed; resolve "last March", "this week" against today), "tag": a tag from {tags} or null, "type": "text", "checklist" or null, "where": "notes", "archive" or "all"}. Search: {input}' },
  { id: 'expenses', group: 'Collect', icon: 'sheet', output: 'note', label: 'Receipts to expenses', hint: 'Totals by month and category, as a table',
    instruction: 'From the receipts, bills and spending in the notes below, make an expense summary. In "text": "## By month" as a Markdown table (Month, Category, Amount, Notes) with a total row per month, then "## By category" as a table of totals, then one or two lines on what stands out. Use the currency in the notes; never invent amounts; list unreadable or unclear ones under "## Check these". Put "Expenses · <period>" in "title".' },
  { id: 'grocery', group: 'Collect', icon: 'cart', output: 'note', label: 'Recipes to grocery list', hint: 'Pick recipes; get one combined list', pick: true,
    instruction: 'Make one combined grocery list for cooking all the recipes below. Combine the same ingredient across recipes and add up the amounts ("Onions – 4"), leave out water, salt and other staples most kitchens have unless a recipe needs a lot, and put each as a short entry in "items", grouped by supermarket aisle (produce, bakery, meat, dairy, pantry, spices, frozen). Put "Groceries for <recipe names>" in "title" and one line in "message" listing the recipes.' },
  { id: 'trip', group: 'Collect', icon: 'map', output: 'note', label: 'Trip planner', hint: 'Pick travel notes; get an itinerary and checklists', pick: true,
    instruction: 'Turn the travel notes below into one trip plan. In "text" write a day-by-day itinerary ("### Day 1 · <date> · <place>", then times and plans as "- " bullets, with bookings and confirmation numbers from the notes). In "items" put the packing list and then the bookings still to make (start those with "Book: "). Put "Trip: <destination>" in "title". Add "reminders" for departures and bookings that have dates.' },
  { id: 'contacts', group: 'Collect', icon: 'phone', output: 'note', label: 'Contacts & numbers', hint: 'Phone, account numbers and addresses into a locked note',
    instruction: 'Collect every phone number, email address, postal address, account or policy number, IFSC/IBAN/SWIFT code and membership or customer ID in the notes below. In "text" write a Markdown table per kind ("## Phones", "## Accounts & IDs", "## Addresses", "## Emails") with the columns Who/what, Number and From note. Copy numbers exactly. Put "Contacts & numbers" in "title".' },
]

export function workflowById(id: WorkflowId): Workflow { return WORKFLOWS.find((w) => w.id === id)! }

export interface Suggestion { action: 'merge' | 'archive' | 'retag' | 'tag' | 'title' | 'label'; ids: string[]; value: string | null; from: string | null; color: string | null; reason: string }
export interface SearchFilters { words: string[]; from: string | null; to: string | null; tag: string | null; type: 'text' | 'checklist' | null; where: 'notes' | 'archive' | 'all' }
export interface WorkflowResult extends PresetResult { suggestions: Suggestion[] | null; filters: SearchFilters | null; noteIds: string[] | null }

export const WORKFLOW_FORMAT = RESULT_FORMAT + ' Also: "suggestions" (array of {"action", "ids", "value", "from", "color", "reason"}) and "filters" (object), only when the task asks for them.'

const DAY = 86_400_000
const ACTIONS = ['merge', 'archive', 'retag', 'tag', 'title', 'label']

// ---------------- Gathering notes ----------------
/** Notes the tools may read: not trashed, never locked or sensitive. */
export function usable(notes: Note[]): Note[] { return notes.filter((n) => !n.isTrashed && !isPrivate(n)) }
const active = (notes: Note[]) => usable(notes).filter((n) => !n.isArchived)
const openItems = (n: Note) => sortedChecklist(n).filter((c) => !c.isChecked)
const dayStart = (ms: number) => { const d = new Date(ms); d.setHours(0, 0, 0, 0); return d.getTime() }

const RECIPE = /\b(recipe|ingredients?|tbsp|tsp|teaspoons?|tablespoons?|cups?|grams?|\d+\s?g\b|bake|simmer|saut[eé]|marinate|preheat|serves)\b/i
const TRAVEL = /\b(trip|travel|flight|hotel|airbnb|itinerary|booking|visa|airport|train|holiday|vacation|passport|check-?in|pnr)\b/i
const MONEY = /(₹|\$|€|£|\brs\.?\s?\d|\binr\b|\busd\b|\btotal\b|\bamount\b|\bpaid\b|\breceipt\b|\bbill\b|\binvoice\b|\bexpense|\bspent\b|\bgst\b)/i
const GOAL = /\b(goals?|habits?|resolutions?|targets?|streak|every ?day|daily|weekly|workout|exercise|gym|run(ning)?|walk(ing)?|meditat\w*|read(ing)?|learn(ing)?|practice|diet|weight|sleep|journal)\b/i
const NUMBERS = /(\+?\d[\d\s\-()]{7,}\d|[\w.+-]+@[\w-]+\.[\w.]+|\b[A-Z]{4}0[A-Z0-9]{6}\b|\b[A-Z]{2}\d{2}[A-Z0-9]{10,30}\b|\b\d{6}\b|\b(account|a\/c|acct|policy|customer id|member(ship)? (no|number|id)|ifsc|iban|swift|address)\b)/i

/** The notes a picking tool offers first: the likeliest at the top. */
export function candidates(id: WorkflowId, notes: Note[]): Note[] {
  const re = id === 'grocery' ? RECIPE : id === 'trip' ? TRAVEL : null
  const list = usable(notes)
  if (!re) return list
  const score = (n: Note) => (re.test(n.title) ? 2 : 0) + (re.test(fullText(n)) ? 1 : 0)
  return [...list].sort((a, b) => score(b) - score(a) || b.updatedAt - a.updatedAt)
}
/** Whether a candidate is ticked to start with. */
export function preselected(id: WorkflowId, n: Note): boolean {
  return id === 'grocery' ? RECIPE.test(n.title) || (RECIPE.test(fullText(n)) && /ingredient/i.test(fullText(n))) : id === 'trip' ? TRAVEL.test(fullText(n)) && Date.now() - n.updatedAt < 120 * DAY : false
}

/** On this day in past years; within 3 days when nothing falls on the day itself. */
export function memoryNotes(notes: Note[], now: number): Note[] {
  const today = new Date(now)
  const near = (window: number) => usable(notes).filter((n) => {
    const d = new Date(n.createdAt)
    if (n.createdAt <= 0 || d.getFullYear() >= today.getFullYear()) return false
    const sameDay = new Date(today.getFullYear(), d.getMonth(), d.getDate()).getTime()
    return Math.abs(sameDay - dayStart(now)) <= window * DAY
  })
  const exact = near(0)
  return (exact.length ? exact : near(3)).sort((a, b) => b.createdAt - a.createdAt).slice(0, 20)
}

/** Which notes each tool reads, newest first, already capped. */
export function gather(id: WorkflowId, notes: Note[], now: number, picked: string[] = []): Note[] {
  const all = active(notes)
  const recent = (days: number) => all.filter((n) => n.updatedAt >= now - days * DAY)
  const byNew = (a: Note, b: Note) => b.updatedAt - a.updatedAt
  const uniq = (list: Note[]) => [...new Map(list.map((n) => [n.id, n])).values()]
  switch (id) {
    case 'digest': return uniq([
      ...recent(7).sort(byNew).slice(0, 40),
      ...all.filter((n) => openItems(n).length > 0).sort(byNew).slice(0, 15),
      ...all.filter((n) => n.reminderTimeMillis != null && n.reminderTimeMillis >= now - DAY && n.reminderTimeMillis <= now + 14 * DAY),
    ])
    case 'briefing': {
      const end = dayStart(now) + DAY
      return uniq([
        ...all.filter((n) => n.reminderTimeMillis != null && n.reminderTimeMillis < end && n.reminderTimeMillis >= now - 7 * DAY),
        ...all.filter((n) => openItems(n).length > 0 && (n.isPinned || n.updatedAt >= now - 14 * DAY)).sort(byNew).slice(0, 15),
      ])
    }
    case 'memory': return memoryNotes(notes, now)
    case 'goals': return all.filter((n) => GOAL.test(fullText(n)) && n.updatedAt >= now - 120 * DAY).sort(byNew).slice(0, 30)
    case 'tidy': return usable(notes).sort(byNew).slice(0, 150)
    case 'titles': return all.filter((n) => !n.title.trim() && fullText(n).trim()).sort(byNew).slice(0, 40)
    case 'colors': return all.filter((n) => n.colorKey === 'DEFAULT' || !n.tagIds.length).filter((n) => fullText(n).trim()).sort(byNew).slice(0, 60)
    case 'search': return []
    case 'expenses': return usable(notes).filter((n) => MONEY.test(fullText(n))).sort(byNew).slice(0, 80)
    case 'grocery':
    case 'trip': return usable(notes).filter((n) => picked.includes(n.id)).slice(0, 12)
    case 'contacts': return usable(notes).filter((n) => NUMBERS.test(fullText(n))).sort(byNew).slice(0, 80)
  }
}

/** One note as the model sees it: id, title, dates, tags and its text (cut). */
export function noteBlock(n: Note, tagPath: (id: string) => string, maxChars: number, now: number): string {
  const tags = n.tagIds.map(tagPath).filter(Boolean)
  const meta = [`written ${localIso(n.createdAt).slice(0, 10)}`, `changed ${localIso(n.updatedAt).slice(0, 10)}`]
  if (n.reminderTimeMillis) meta.push(`reminder ${localIso(n.reminderTimeMillis).replace('T', ' ')}${n.reminderTimeMillis < now ? ' (past)' : ''}`)
  if (tags.length) meta.push(`tags: ${tags.join(', ')}`)
  if (n.isPinned) meta.push('pinned')
  if (n.isArchived) meta.push('archived')
  if (n.colorKey !== 'DEFAULT') meta.push(`colour ${n.colorKey.toLowerCase()}`)
  const lines = [`[${n.id}] ${n.title.trim() || '(untitled)'} · ${meta.join(' · ')}`]
  if (n.body.trim()) lines.push(n.body.trim())
  const items = sortedChecklist(n)
  if (items.length) lines.push(...items.map((c) => `${'  '.repeat(c.indentLevel)}[${c.isChecked ? 'x' : ' '}] ${c.text}`))
  for (const a of n.attachments) { const t = [a.caption, a.transcript].filter((x) => x.trim()).join(' — '); if (t) lines.push(`(${a.type.toLowerCase()}: ${t})`) }
  const text = lines.join('\n')
  return text.length > maxChars ? text.slice(0, maxChars) + ' …(cut)' : text
}

/** How much of each note to send: short for tools that scan many notes. */
const PER_NOTE: Record<WorkflowId, number> = { digest: 1200, briefing: 1500, memory: 1500, goals: 1500, tidy: 300, titles: 600, colors: 400, search: 0, expenses: 2000, grocery: 4000, trip: 5000, contacts: 2500 }
const BUDGET = 60_000

export function buildContext(id: WorkflowId, notes: Note[], tagPath: (id: string) => string, now: number): string {
  const out: string[] = []
  let used = 0
  for (const n of notes) {
    const block = noteBlock(n, tagPath, PER_NOTE[id], now)
    if (used + block.length > BUDGET) break
    out.push(block)
    used += block.length + 2
  }
  return out.join('\n\n')
}

export function buildWorkflowPrompt(w: Workflow, input: string, allTags: string[], now: number): string {
  const instruction = w.instruction
    .replace('{input}', input.trim())
    .replace(/\{tags\}/g, allTags.length ? allTags.slice(0, 80).join(', ') : '(none yet)')
    .replace('{colors}', NOTE_COLORS.map((c) => c.key).filter((k) => k !== 'DEFAULT').join(', '))
  return [
    'You help the user of MyKeep, a notes app, with their notes. Notes are given as "[id] title · details" followed by their text.',
    `Today is ${new Date(now).toLocaleDateString('en-US', { weekday: 'long' })} ${localIso(now).slice(0, 10)}.`,
    'Answer in the language most of the notes are written in. Use only note ids that appear below.',
    `Task: ${instruction}`,
    WORKFLOW_FORMAT,
  ].join('\n')
}

// ---------------- Reading the answer ----------------
export function parseWorkflowResult(raw: string, knownIds: Set<string>): WorkflowResult | null {
  const base = parsePresetResult(raw)
  if (!base) return null
  let j: Record<string, unknown> = {}
  try {
    let s = raw.trim()
    const fence = /```(?:json)?\s*([\s\S]*?)```/.exec(s)
    if (fence) s = fence[1].trim()
    j = JSON.parse(s.slice(s.indexOf('{'), s.lastIndexOf('}') + 1))
  } catch { /* plain text answer */ }
  const str = (v: unknown) => (typeof v === 'string' && v.trim() ? v.trim() : null)
  const suggestions = Array.isArray(j.suggestions)
    ? (j.suggestions as Record<string, unknown>[]).filter((x) => x && typeof x === 'object').map((x) => ({
      action: String(x.action ?? '') as Suggestion['action'],
      ids: (Array.isArray(x.ids) ? x.ids : [x.ids]).map((i) => String(i ?? '').trim()).filter((i) => knownIds.has(i)),
      value: str(x.value), from: str(x.from), color: str(x.color)?.toUpperCase() ?? null, reason: str(x.reason) ?? '',
    })).filter((x) => ACTIONS.includes(x.action) && x.ids.length > 0 && (x.action === 'merge' ? x.ids.length > 1 : true) && (['retag', 'tag', 'title', 'label'].includes(x.action) ? !!x.value : true))
    : null
  let filters: SearchFilters | null = null
  if (j.filters && typeof j.filters === 'object') {
    const f = j.filters as Record<string, unknown>
    filters = {
      words: (Array.isArray(f.words) ? f.words : []).map((w) => String(w ?? '').trim()).filter(Boolean),
      from: str(f.from), to: str(f.to), tag: str(f.tag),
      type: f.type === 'text' || f.type === 'checklist' ? f.type : null,
      where: f.where === 'archive' || f.where === 'all' ? f.where : 'notes',
    }
  }
  return { ...base, suggestions: suggestions?.length ? suggestions : null, filters, noteIds: null }
}

// ---------------- Smart search ----------------
/** Finds the notes that match the model's filters: any of the words, within the dates and tag. */
export function applyFilters(f: SearchFilters, notes: Note[], tagPath: (id: string) => string, limit = 30): Note[] {
  const from = f.from ? parseLocalTime(f.from.slice(0, 10)) : null
  const to = f.to ? parseLocalTime(f.to.slice(0, 10)) : null
  const fromMs = from != null ? dayStart(from) : null
  const toMs = to != null ? dayStart(to) + DAY - 1 : null
  const words = f.words.map((w) => w.toLowerCase()).filter((w) => w.length >= 2)
  const tag = f.tag?.toLowerCase().replace(/ › /g, '/') ?? null
  return usable(notes)
    .filter((n) => f.where === 'all' ? true : f.where === 'archive' ? n.isArchived : !n.isArchived)
    .filter((n) => !f.type || (f.type === 'checklist') === (n.noteType === 'CHECKLIST'))
    .filter((n) => fromMs == null || Math.max(n.createdAt, n.updatedAt) >= fromMs)
    .filter((n) => toMs == null || Math.min(n.createdAt, n.updatedAt) <= toMs)
    .filter((n) => !tag || n.tagIds.some((t) => { const p = tagPath(t).toLowerCase().replace(/ › /g, '/'); return p === tag || p.startsWith(tag + '/') || p.split('/').pop() === tag }))
    .map((n) => {
      const title = n.title.toLowerCase()
      const text = fullText(n).toLowerCase()
      const score = words.reduce((s, w) => s + (title.includes(w) ? 3 : 0) + (text.includes(w) ? 1 : 0), 0)
      return { n, score }
    })
    .filter((x) => !words.length || x.score > 0)
    .sort((a, b) => b.score - a.score || b.n.updatedAt - a.n.updatedAt)
    .slice(0, limit)
    .map((x) => x.n)
}

// ---------------- Running a tool ----------------
export class NothingToDo extends Error {}

export async function runWorkflow(
  cfg: AiConfig, w: Workflow, notes: Note[], tagPath: (id: string) => string, allTags: string[],
  opts: { input?: string; picked?: string[]; now?: number; signal?: AbortSignal } = {},
): Promise<WorkflowResult> {
  const now = opts.now ?? Date.now()
  const used = gather(w.id, notes, now, opts.picked)
  if (w.id !== 'search' && !used.length) throw new NothingToDo(emptyMessage(w.id))
  const context = w.id === 'search' ? `Search: ${opts.input ?? ''}` : buildContext(w.id, used, tagPath, now)
  const reply = await callModel(cfg, buildWorkflowPrompt(w, opts.input ?? '', allTags, now), [{ role: 'user', text: context }], [], { json: true, signal: opts.signal })
  const r = parseWorkflowResult(reply.text, new Set(used.map((n) => n.id)))
  if (!r) throw new Error('The AI sent back an empty answer. Try again.')
  if (w.id === 'search') {
    const f = r.filters ?? { words: (opts.input ?? '').split(/\s+/).filter(Boolean), from: null, to: null, tag: null, type: null, where: 'notes' }
    return { ...r, filters: f, noteIds: applyFilters(f, notes, tagPath).map((n) => n.id) }
  }
  if (w.id === 'grocery' && r.items) {
    // The app's own aisle order, the same as "Sort by aisle" on a list; the model's order within an aisle.
    r.items = r.items.map((t, i) => ({ t, i, a: classifyAisle(t) })).sort((x, y) => x.a - y.a || x.i - y.i).map((x) => x.t)
  }
  return r
}

export function emptyMessage(id: WorkflowId): string {
  switch (id) {
    case 'memory': return 'No notes from this day in past years yet.'
    case 'titles': return 'Every note already has a title.'
    case 'colors': return 'Every note already has a colour and a tag.'
    case 'expenses': return 'No receipts, bills or amounts found in your notes.'
    case 'contacts': return 'No phone numbers, account numbers or addresses found in your notes.'
    case 'goals': return 'No goals or habits found in notes from the last few months.'
    case 'briefing': return 'Nothing due today and no open to-dos. Enjoy the day!'
    case 'grocery': return 'Pick at least one recipe note.'
    case 'trip': return 'Pick at least one travel note.'
    default: return 'There are no notes to work with yet.'
  }
}

/** A short line describing a suggestion, for the approve list. */
export function describeSuggestion(s: Suggestion, titleOf: (id: string) => string): string {
  const names = s.ids.map((id) => `“${titleOf(id)}”`)
  const list = names.length > 3 ? `${names.slice(0, 3).join(', ')} and ${names.length - 3} more` : names.join(', ')
  switch (s.action) {
    case 'merge': return `Merge ${names.slice(1).join(', ')} into ${names[0]}`
    case 'archive': return `Archive ${list}`
    case 'retag': return `Retag ${list} from ${s.from ?? '?'} to ${s.value}`
    case 'tag': return `Tag ${list} with ${s.value}`
    case 'title': return `Title ${list}: “${s.value}”`
    case 'label': return `${list}: tag ${s.value}${s.color ? `, ${s.color.toLowerCase()}` : ''}`
  }
}

// ---------------- The weekly digest, every Sunday ----------------
/** Midnight at the start of the latest Sunday (today, on a Sunday). */
export function lastSunday(now: number): number {
  const d = new Date(now)
  d.setHours(0, 0, 0, 0)
  d.setDate(d.getDate() - d.getDay())
  return d.getTime()
}
/** Whether this week's automatic digest is still to be made. */
export function digestDue(enabled: boolean, lastAt: number, now: number): boolean {
  return enabled && lastAt < lastSunday(now)
}

// ---------------- Approving a suggestion ----------------
/** Carries out one approved suggestion with the assistant's own tools, so Undo puts it all back. */
export async function applySuggestion(s: Suggestion, port: NotesPort, fx: TurnEffects): Promise<string | null> {
  const call = (name: string, args: Record<string, unknown>) => runTool({ id: name, name, args }, port, fx) as Promise<{ error?: string }>
  let r: { error?: string } | undefined
  switch (s.action) {
    case 'archive': r = await call('organize_notes', { ids: s.ids, action: 'archive' }); break
    case 'tag': r = await call('tag_notes', { ids: s.ids, add: [s.value] }); break
    case 'retag': r = await call('tag_notes', { ids: s.ids, add: [s.value], remove: s.from ? [s.from] : [] }); break
    case 'title': r = await call('update_note', { id: s.ids[0], title: s.value }); break
    case 'label':
      r = await call('tag_notes', { ids: s.ids, add: [s.value] })
      if (!r?.error && s.color && NOTE_COLORS.some((c) => c.key === s.color)) for (const id of s.ids) await call('update_note', { id, color: s.color })
      break
    case 'merge': {
      const all = port.notes()
      const notes = s.ids.map((id) => all.find((n) => n.id === id)).filter((n): n is Note => !!n && !isPrivate(n) && !n.isTrashed)
      if (notes.length < 2) return 'Those notes have changed; nothing to merge.'
      for (const n of notes) await rememberBefore(fx, n, port)
      await port.merge(notes[0].id, notes.slice(1).map((n) => n.id))
      fx.actions.push(`Merged ${notes.length} notes into “${notes[0].title.trim() || 'Untitled'}”`)
      return null
    }
  }
  return r?.error ?? null
}
