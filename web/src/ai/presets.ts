// One-tap AI actions inside a note (the ✨ button). The model answers with a small JSON object,
// which the app shows as a preview to Replace, Insert or save as a new note. Same presets, prompt
// and JSON on Android (AiPresets.kt).
import { sortedChecklist, type Note } from '../model'
import { callModel, type AiConfig, type AiImage } from './providers'
import { contentTokens, normalizeUrlKey, stripMarkdown } from './deepInsights'
import { localIso } from './tools'

export type PresetId =
  | 'summarize' | 'checklist' | 'grammar' | 'translate' | 'shorten' | 'expand' | 'actions' | 'dates' | 'title_tags' | 'images' | 'custom'
  | 'tone' | 'continue' | 'bilingual' | 'steps' | 'template' | 'restructure' | 'study' | 'trip' | 'minutes' | 'debate' | 'email' | 'message'
  | 'photo_note' | 'handwriting' | 'ask_photo'
  | 'replies' | 'bills' | 'expiry' | 'medicine' | 'recipe' | 'explain' | 'code' | 'decision' | 'breakdown' | 'followups' | 'cleanup' | 'circular' | 'maintenance'

/** Sections of the ✨ list, in order. */
export type PresetGroup = 'Write' | 'Organise' | 'Create' | 'Share' | 'Everyday helpers' | 'Photos' | 'Your own'
export const PRESET_GROUPS: PresetGroup[] = ['Write', 'Organise', 'Create', 'Share', 'Everyday helpers', 'Photos', 'Your own']

export type PresetInput = 'language' | 'prompt' | 'tone' | 'template' | 'scale' | 'restructure'

export interface Preset {
  id: PresetId; label: string; hint: string; group: PresetGroup; instruction: string
  needsInput?: PresetInput
  /** Sends the note's photos with the request; only offered when the note has some. */
  usesImages?: boolean
  /** Also sends the note's photos when it has some (a prescription, a bill, a school circular), but works on text alone too. */
  photosToo?: boolean
}

/** Ready-made choices for the presets that ask for something. Same lists on Android. */
export const LANGUAGE_CHOICES = ['English', 'Hindi', 'Gujarati', 'Marathi', 'Spanish', 'French', 'German', 'Arabic', 'Chinese', 'Japanese']
export const TONE_CHOICES = ['Professional', 'Friendly', 'Formal', 'Casual', 'Confident', 'Polite', 'Simple']
/** Quick picks for the recipe scaler. */
export const SCALE_CHOICES = ['to double the amounts', 'to halve the amounts', 'for 6 people', 'in metric units (g, ml, °C)', 'in cups and spoons']
export const TEMPLATE_CHOICES = ['Meeting notes', 'Trip plan', 'Project brief', 'Weekly plan', 'Event plan', 'Recipe', 'Bug report', 'Daily journal']
/** Quick structure styles for lossless Restructure note. Same list on Android (AiPresets.kt). */
export const RESTRUCTURE_STYLES = [
  'Auto (best fit — pick the cleanest mix of headings, bullets, tables & sections)',
  'Sections & bullets (logical ## headings with grouped bullet points)',
  'Table / Reference card (structured Markdown table + key details)',
  'Action plan / Checklist (grouped tasks keeping [x]/[ ] states + reference details)',
  'Chronological / Timeline (ordered cleanly by date and time)',
]
export const RESTRUCTURE_STYLE_LABELS = [
  'Auto (best fit)',
  'Sections & bullets',
  'Table / Reference card',
  'Action plan / Checklist',
  'Chronological / Timeline',
]

export function restructureGuidance(labelOrCustom: string): string {
  const trimmed = labelOrCustom.trim()
  if (!trimmed) return RESTRUCTURE_STYLES[0]
  const idx = RESTRUCTURE_STYLE_LABELS.findIndex((l) => l.toLowerCase() === trimmed.toLowerCase())
  return idx >= 0 ? RESTRUCTURE_STYLES[idx] : trimmed
}

export const PRESETS: Preset[] = [
  { id: 'summarize', group: 'Write', label: 'Summarise', hint: 'The key points in a few bullets', instruction: 'Summarise the note as a short list of key points ("- " bullets) in "text". Keep every important fact, name, number and date.' },
  { id: 'grammar', group: 'Write', label: 'Fix spelling & grammar', hint: 'Same words, mistakes fixed', instruction: 'Fix spelling, grammar and punctuation. Keep the meaning, tone, language, line breaks and Markdown. Put the corrected text in "text" (or corrected list entries in "items" for a checklist).' },
  { id: 'shorten', group: 'Write', label: 'Make it shorter', hint: 'Tighter, nothing important lost', instruction: 'Rewrite the note about half as long, keeping every important fact. Put it in "text" (or "items" for a checklist).' },
  { id: 'expand', group: 'Write', label: 'Make it clearer', hint: 'Fuller sentences, nothing invented', instruction: 'Rewrite the note in clear, complete sentences with a tidy structure. Do not add facts that are not in the note. Put it in "text".' },
  { id: 'tone', group: 'Write', label: 'Change the tone', hint: 'More professional, friendlier…', needsInput: 'tone', instruction: 'Rewrite the note in a {input} tone. Keep every fact, the language and the Markdown. Put it in "text" (or "items" for a checklist).' },
  { id: 'continue', group: 'Write', label: 'Continue writing', hint: 'Picks up where you left off', instruction: 'Continue the note from where it ends, in the same voice, language and format: one to three paragraphs, or 3 to 8 more entries for a list. Put only the new part in "text" (or "items" for a list). Do not repeat what is already there.' },
  { id: 'translate', group: 'Write', label: 'Translate', hint: 'Into the language you pick', needsInput: 'language', instruction: 'Translate the note into {input}. Keep the Markdown and line breaks. Put the translation in "text" (and list entries in "items" for a checklist) and the translated title in "title".' },
  { id: 'bilingual', group: 'Write', label: 'Side-by-side translation', hint: 'Original and translation together', needsInput: 'language', instruction: 'Make a bilingual version of the note: its own language and {input}, side by side. In "text" write a Markdown table with two columns, headed with the two language names, and one row per sentence, heading or list entry: the original on the left and the translation on the right. Keep the note\'s order.' },
  { id: 'checklist', group: 'Organise', label: 'Make a checklist', hint: 'Turn the text into tickable items', instruction: 'Turn the note into a checklist: put each task or item as a short entry in "items". Keep the order. Leave out headings and filler.' },
  { id: 'actions', group: 'Organise', label: 'Pull out to-dos', hint: 'A checklist of every task, voice notes too', instruction: 'Find every task, to-do or action item in the note, its voice-note transcripts and attachment text. Put each as a short entry in "items". If there are none, say so in "message".' },
  { id: 'steps', group: 'Organise', label: 'Break into steps', hint: 'A big task as dated steps', instruction: 'Break the task or goal in the note (for example "plan Diwali party") into 5 to 15 concrete steps, in order. Put each step in "items", starting with its target date when that helps ("Sat 12 Oct – Book the caterer"). Plan backwards from any deadline in the note, starting no earlier than today. Add "reminders" for the 1 to 4 steps that matter most.' },
  { id: 'dates', group: 'Organise', label: 'Find dates & reminders', hint: 'Set reminders or add to Google Calendar', instruction: 'Find every date, deadline or appointment in the note. For each, add an entry to "reminders" with "what" (a few words) and "at" (local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today). If there are none, say so in "message".' },
  { id: 'title_tags', group: 'Organise', label: 'Suggest title & tags', hint: 'A clear title and 1 to 3 tags', instruction: 'Suggest a short, specific title in "title" and 1 to 3 tags in "tags". Prefer tags the user already has: {tags}.' },
  { id: 'template', group: 'Organise', label: 'Fill a template', hint: 'Meeting note, trip plan, brief… from a rough line', needsInput: 'template', instruction: 'Turn the note, even if it is only a rough line, into a filled-in "{input}": use the usual headings and fields for that kind of document and fill them from the note. Where the note says nothing, put a short placeholder in square brackets such as [time]; never invent facts. Put it in "text" and a fitting title in "title".' },
  { id: 'restructure', group: 'Organise', label: 'Restructure note', hint: 'Reorganise cleanly without losing any details', needsInput: 'restructure', instruction: 'Restructure and reorganise the note using this style or guidance: {input}. STRICT LOSSLESS RULE: keep 100% of every fact, URL, [[note link]], email, phone number, number, price, date, time, name, code/ID, caveat and checked [x]/unchecked [ ] task state from the note; never omit, summarise away or invent facts; only remove exact duplicate lines and improve hierarchy with clear Markdown headings, bullets, tables or logical groups. Put the restructured Markdown in "text" (or for a checklist note kept as a checklist, put entries in "items" prefixed with "[x] " for ticked items and "[ ] " for unticked items).' },
  { id: 'study', group: 'Create', label: 'Flashcards & quiz', hint: 'Test yourself on this note', instruction: 'Make study material from the note, using only its facts. In "text" write "## Flashcards" with 6 to 12 cards, each as a line "**Q:** question" followed by a line "A: answer"; then "## Quiz" with 5 multiple-choice questions (options a) to d)); then "## Answers" listing the quiz answers. Put a title like "Study: <topic>" in "title".' },
  { id: 'trip', group: 'Create', label: 'Trip plan', hint: 'Day-by-day itinerary, packing & bookings', instruction: 'Turn the travel details in the note into a trip plan. In "text" write a day-by-day itinerary ("### Day 1 · <date> · <place>", then times and plans as "- " bullets). In "items" put the packing list and then the bookings still to make (start those with "Book: "). Put "Trip: <destination>" in "title". Add "reminders" for departures and bookings that have dates.' },
  { id: 'minutes', group: 'Create', label: 'Meeting minutes', hint: 'Decisions, owners and dates, voice notes too', instruction: 'Turn the meeting in the note and its voice-recording transcripts into minutes. In "text" write "## Summary" (two or three lines), "## Decisions" (bullets), "## Action items" as a Markdown table with the columns Action, Owner and Due, and "## Open questions". Use "?" for an unknown owner or date. Put "Minutes: <topic>" in "title". Add "reminders" for action items that have a due date. If the note has no meeting in it, say so in "message".' },
  { id: 'debate', group: 'Create', label: 'Argue both sides', hint: 'For and against a decision you\'re weighing', instruction: 'The note is about a decision the user is weighing. In "text" write "## For" and "## Against", each with the 3 to 6 strongest arguments (add ones the note does not mention and mark them "(new)"), then "## Questions to settle" and "## Leaning": one or two lines on which way the arguments lean and why. Be fair to both sides.' },
  { id: 'email', group: 'Share', label: 'Draft an email', hint: 'A polished email from the note', instruction: 'Write a polished, ready-to-send email based on the note. Put the subject line in "title" and the email itself (greeting, short paragraphs, sign-off; no subject line, no Markdown) in "text".' },
  { id: 'message', group: 'Share', label: 'Draft a WhatsApp message', hint: 'Short and friendly, ready to send', instruction: 'Write a short, friendly chat message (for WhatsApp) based on the note, ready to send. Plain text, no Markdown headings; short lines; a couple of emoji are fine. Put it in "text".' },
  // Everyday helpers (AI ideas 26 to 49). Dates they find can become separate reminder notes.
  { id: 'replies', group: 'Everyday helpers', label: 'Suggest replies', hint: 'Three replies to a pasted message or email', instruction: 'The note holds a message the user received (WhatsApp, SMS or email), maybe with some of their own thoughts. Write three replies the user could send, each with a different tone: warm and friendly, short and to the point, and polite but firm (or declining, if that fits). Match the language and formality of the message. Put them in "text" as Markdown, each under a bold heading like "**1. Friendly**", ready to copy. Leave "title" null.' },
  { id: 'bills', group: 'Everyday helpers', label: 'Bill due dates', hint: 'Spot amounts and due dates, then set reminders', photosToo: true, instruction: 'Find every bill, invoice, fee or payment in the note and its photos. In "text" list each as "- **Biller**: amount, due date" (add the account or reference number when there is one). For each due date add two entries to "reminders": "Pay <biller> (<amount>)" two days before the due date, and "<biller> due today" on the due date; "at" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today; leave out dates already past. If you find no bills, say so in "message".' },
  { id: 'expiry', group: 'Everyday helpers', label: 'Warranty & expiry dates', hint: 'Warranties, passports, insurance: warn ahead', photosToo: true, instruction: 'Find every warranty, guarantee, expiry, renewal or validity date in the note and its photos (warranties, passports, visas, licences, insurance policies, subscriptions, ID cards, food or medicine). In "text" list each as "- **Item**: expires on DATE" with the policy or document number when there is one. Work out end dates from purchase dates and warranty lengths when needed. For each, add a reminder "Renew <item>" (or "<item> warranty ends") ahead of time: six months before for passports and visas, one month before for everything else; "at" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today; leave out dates already past. If you find none, say so in "message".' },
  { id: 'medicine', group: 'Everyday helpers', label: 'Medicine schedule', hint: 'A prescription becomes a dose checklist', photosToo: true, instruction: 'The note or its photos hold a prescription or medicine instructions. Make a dose checklist in "items", one entry per dose, grouped by time of day and in order, like "Morning (8:00): Paracetamol 500 mg, 1 tablet after food". Say how many days each medicine runs for. Add one reminder per daily dose time for the first day, with "what" like "Morning medicines", "at" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today; leave out dates already past. Put a title like "Medicine schedule" in "title". In "message" briefly say to check the schedule against the prescription and with a doctor or pharmacist, and mention anything you could not read clearly. Never invent a dose.' },
  { id: 'recipe', group: 'Everyday helpers', label: 'Scale a recipe', hint: 'Double it, change servings, or convert units', needsInput: 'scale', instruction: 'The note is a recipe. Rewrite it {input}. Scale every ingredient amount (round to sensible kitchen amounts), convert units if asked, and adjust times, tin sizes and servings where they change. Keep the steps. Put the whole recipe in "text" as Markdown with an ingredient list, and a new title in "title" (like "Pancakes (serves 8)").' },
  { id: 'explain', group: 'Everyday helpers', label: 'Explain simply', hint: 'Hard ideas in plain words, with an example', instruction: 'Explain what this note is about in simple, plain words, as if to a curious 15-year-old: what the main ideas mean, why they matter, and one everyday example or analogy. Define any jargon. Keep it under 250 words. Put it in "text" as Markdown.' },
  { id: 'code', group: 'Everyday helpers', label: 'Explain or fix code', hint: 'What a snippet or command does, and any bugs', instruction: 'The note holds code, a shell command or a config snippet. In "text" (Markdown): first explain in a few plain bullets what it does, then point out bugs, risks (like destructive commands) or mistakes, then give a corrected version in a fenced code block with the right language. If it looks correct, say so and suggest one improvement at most.' },
  { id: 'decision', group: 'Everyday helpers', label: 'Decision matrix', hint: 'Pros and cons become a scored table', instruction: 'The note weighs a decision (options, pros and cons). Pick 3 to 6 criteria that matter from the note, give each a weight from 1 to 3, and score every option from 1 to 5 on each. In "text" put a Markdown table (options as rows, criteria as columns, then a weighted total), then one short paragraph naming the winner, why, and what could change the answer. Base scores on what the note says; say when a score is a guess.' },
  { id: 'breakdown', group: 'Everyday helpers', label: 'Break into milestones', hint: 'An idea becomes steps you can tick', instruction: 'The note holds an idea, goal or project. Break it into 3 to 6 milestones, each with 2 to 5 concrete steps, in order. Put every step in "items" as "Milestone name: step" so they can be ticked off. In "text" put a short Markdown overview with each milestone as a heading and a rough time for it.' },
  { id: 'followups', group: 'Everyday helpers', label: 'Find follow-ups', hint: 'Promises like "I\'ll get back to…" with reminders', instruction: 'Find every promise or open loop in the note: things the user said they would do, get back to, check, send, call or reply to, and things others owe them. Put each in "items" as "Follow up with <who>: <what>". For each, add a reminder: the date it was promised for if there is one, otherwise two working days from today; "at" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today; leave out dates already past. If there are none, say so in "message".' },
  { id: 'cleanup', group: 'Everyday helpers', label: 'Clean up formatting', hint: 'Tidy messy pasted text, bullets and spacing', instruction: 'Clean up the formatting only: join broken lines, remove stray symbols, extra spaces and blank lines, turn list-like lines into "- " bullets or numbered lists, add headings where the text clearly has sections, and fix obvious copy-paste junk (like "Sent from my iPhone" or repeated headers). Do not change, add or drop any words otherwise. Put the result in "text".' },
  { id: 'circular', group: 'Everyday helpers', label: 'School circular to plan', hint: 'Dates, things to bring and to-dos for the family', photosToo: true, instruction: 'The note or its photos hold a school, club or family notice. In "items" list every to-do: things to bring, forms to sign, fees to pay, clothes to prepare, each with its date ("Fri 14 Mar: send PE kit"). For each date, add a reminder the evening before at 19:00 with "what" saying what to get ready (and the event day itself at 08:00 when it is an event); "at" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today; leave out dates already past. Put a short title like "Sports day plan" in "title". In "text" give a two-line summary of what the notice is about.' },
  { id: 'maintenance', group: 'Everyday helpers', label: 'Service schedule', hint: 'AC, car, water filter: when is the next service', instruction: 'The note is a log of home or vehicle servicing (AC, car, bike, water filter or purifier, boiler, pest control, chimney, and so on). In "text" put a Markdown table with each item, when it was last done and when the next one is due. Use the interval written in the note, otherwise a common one (AC every 6 months, car every 12 months or 10,000 km, water filter every 6 months, purifier candle every 3 months, pest control every 6 months) and say which you assumed. For each next due date add a reminder "Service <item>"; if it is already overdue, add one for tomorrow; "at" is local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today; leave out dates already past.' },
  { id: 'images', group: 'Photos', label: 'Read text from images', hint: 'Receipts, screenshots, documents', usesImages: true, instruction: 'Read all the text in the attached images, including handwriting. Put it in "text", tidied into lines and Markdown (a receipt as a list of items with prices and the total). Put a short title in "title".' },
  { id: 'photo_note', group: 'Photos', label: 'Photo to tidy note', hint: 'Whiteboard, bill or label into a clean note', usesImages: true, instruction: 'Look at the attached photos (a whiteboard, bill, receipt, product label, form or document) and turn them into a clean, structured note. Put a short title in "title" and Markdown in "text": headings, bullets and tables where they help (a bill: who it is from, amount, due date and account number; a whiteboard: its points and any diagram described in words; a label: product, key facts, ingredients or specs, expiry). Add "reminders" for due dates and expiry dates. Leave out nothing important.' },
  { id: 'handwriting', group: 'Photos', label: 'Tidy handwriting', hint: 'Handwritten pages into clean text', usesImages: true, instruction: 'Read the handwriting in the attached photos. Put it in "text" as tidy, correctly spelled text that keeps the writer\'s words, order, headings and lists (use "- " bullets and "[ ]" for to-dos). Write [?] for a word you cannot read. Put a short title in "title".' },
  { id: 'ask_photo', group: 'Photos', label: 'Ask about the photos', hint: 'e.g. When does the warranty end?', usesImages: true, needsInput: 'prompt', instruction: 'Answer this question about the attached photos and the note: {input}\nPut a short, direct answer in "message", quoting what the photo says as evidence. If the answer is a date that matters (an end date, due date or expiry), also add it to "reminders". Leave "text" empty unless the question asks you to write something.' },
  { id: 'custom', group: 'Your own', label: 'Your own prompt', hint: 'Tell the AI what to do', needsInput: 'prompt', instruction: '{input}' },
]

export function presetById(id: PresetId): Preset { return PRESETS.find((p) => p.id === id)! }

export interface PresetResult {
  title: string | null
  text: string | null
  items: string[] | null
  tags: string[] | null
  reminders: { what: string; at: string }[] | null
  message: string | null
}

export const RESULT_FORMAT = 'Answer with one JSON object with these keys, using null for any you don\'t fill: ' +
  '"title" (string), "text" (string, Markdown allowed), "items" (array of strings, for checklist entries), ' +
  '"tags" (array of strings), "reminders" (array of {"what": string, "at": "YYYY-MM-DDTHH:MM"}), "message" (string, a short note to the user).'

export interface RestructureAudit {
  passed: boolean
  missingItems: string[]
  checkedCount: number
  preservedCount: number
}

const CHECKBOX_PREFIX_RE = /^\[([xX ])\]\s*(.+)$/

/** Parses an optional `[x] ` / `[ ] ` prefix from a checklist entry string so checked states survive restructuring. */
export function parseChecklistLine(raw: string): { text: string; isChecked: boolean } {
  const t = raw.trim()
  const m = CHECKBOX_PREFIX_RE.exec(t)
  if (!m) return { text: t, isChecked: false }
  return { text: m[2].trim(), isChecked: m[1].toLowerCase() === 'x' }
}

/** What the model sees of the note: title, text (or the selected part), list, tags, reminder and attachment text. */
export function noteForPrompt(n: Note, tagNames: string[], selection?: string): string {
  const lines = [`Title: ${n.title || '(none)'}`]
  if (selection) lines.push('Selected text (work on this part only):', selection)
  else {
    if (n.body.trim()) lines.push('Text:', n.body)
    const items = sortedChecklist(n)
    if (items.length) lines.push('Checklist:', ...items.map((c) => `${'  '.repeat(c.indentLevel)}[${c.isChecked ? 'x' : ' '}] ${c.text}`))
    const extra = n.attachments.filter((a) => a.transcript.trim() || a.caption.trim())
    if (extra.length) lines.push('Attachments:', ...extra.map((a) => `- ${a.type.toLowerCase()}: ${[a.caption, a.transcript].filter((x) => x.trim()).join(' — ')}`))
    if (n.reminderTimeMillis != null) lines.push(`Reminder set: ${localIso(n.reminderTimeMillis)}`)
  }
  if (tagNames.length) lines.push(`Tags: ${tagNames.join(', ')}`)
  return lines.join('\n')
}

export function buildPresetPrompt(preset: Preset, input: string, allTags: string[], now = Date.now()): string {
  const instruction = preset.instruction
    .replace('{input}', input.trim())
    .replace('{tags}', allTags.length ? allTags.slice(0, 80).join(', ') : '(none yet)')
  return [
    'You help edit one note in the user\'s notes app, MyKeep.',
    `Today is ${new Date(now).toLocaleDateString('en-US', { weekday: 'long' })} ${localIso(now).slice(0, 10)}.`,
    'Unless asked to translate, answer in the language the note is written in.',
    `Task: ${instruction}`,
    RESULT_FORMAT,
  ].join('\n')
}

/** Reads the model's JSON, tolerating code fences and stray text around it. */
export function parsePresetResult(raw: string): PresetResult | null {
  const empty: PresetResult = { title: null, text: null, items: null, tags: null, reminders: null, message: null }
  let s = raw.trim()
  const fence = /```(?:json)?\s*([\s\S]*?)```/.exec(s)
  if (fence) s = fence[1].trim()
  const start = s.indexOf('{')
  const end = s.lastIndexOf('}')
  if (start < 0 || end <= start) return raw.trim() ? { ...empty, text: raw.trim() } : null
  try {
    const j = JSON.parse(s.slice(start, end + 1))
    const strOrNull = (v: unknown) => (typeof v === 'string' && v.trim() ? v : null)
    const list = (v: unknown) => (Array.isArray(v) ? v.map((x) => String(typeof x === 'object' && x && 'text' in x ? (x as { text: unknown }).text : x ?? '').trim()).filter(Boolean) : null)
    const items = list(j.items)
    const tags = list(j.tags)
    const reminders = Array.isArray(j.reminders)
      ? j.reminders.filter((r: unknown) => r && typeof r === 'object').map((r: { what?: unknown; at?: unknown }) => ({ what: String(r.what ?? '').trim(), at: String(r.at ?? '').trim() })).filter((r: { at: string }) => r.at)
      : null
    return {
      title: strOrNull(j.title), text: strOrNull(j.text),
      items: items?.length ? items : null, tags: tags?.length ? tags : null,
      reminders: reminders?.length ? reminders : null, message: strOrNull(j.message),
    }
  } catch {
    return { ...empty, text: raw.trim() }
  }
}

export async function runPreset(cfg: AiConfig, preset: Preset, input: string, noteText: string, allTags: string[], images: AiImage[] = [], signal?: AbortSignal): Promise<PresetResult> {
  const effectiveInput = preset.id === 'restructure' ? restructureGuidance(input) : input
  const reply = await callModel(cfg, buildPresetPrompt(preset, effectiveInput, allTags), [{ role: 'user', text: noteText, images }], [], { json: true, signal })
  const result = parsePresetResult(reply.text)
  if (!result) throw new Error('The AI sent back an empty answer. Try again.')
  return result
}

// ---------------- Lossless Restructure Preservation Audit & 1-Tap Restore Fix ----------------
const AUDIT_URL_RE = /https?:\/\/[^\s<>()[\]"']+/gi
const AUDIT_LINK_RE = /\[\[([^\]\n]+)\]\]/g
const AUDIT_EMAIL_RE = /[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}/g
const AUDIT_PHONE_RE = /(?<!\d)(?:\+?\d[\d\s().-]{8,16}\d)(?!\d)/g
const AUDIT_CODE_RE = /\b(?=[A-Za-z0-9-]*[A-Za-z])(?=[A-Za-z0-9-]*\d{2,})[A-Za-z0-9][A-Za-z0-9-]{3,}\b/g
const AUDIT_NUM_RE = /\b\d{1,3}(?:,\d{3})+(?:\.\d+)?|\b\d{2,}(?:\.\d+)?\b/g
const AUDIT_WORD_RE = /[\p{L}]{4,}/gu
const AUDIT_STOP = new Set([
  'this', 'that', 'with', 'from', 'have', 'were', 'been', 'they', 'their', 'there', 'where', 'when',
  'what', 'which', 'will', 'would', 'could', 'should', 'about', 'into', 'your', 'more', 'some', 'also',
  'only', 'just', 'very', 'than', 'then', 'them', 'these', 'those', 'here', 'each', 'other', 'note',
])

/**
 * Deterministic client-side lossless verification comparing the original note content against a
 * restructured draft across URLs, `[[note links]]`, emails, phones, codes/IDs, numbers/prices/dates,
 * checked `[x]` items, and substantive word coverage. Same algorithm on Android (AiPresets.kt).
 */
export function auditRestructurePreservation(
  originalBody: string,
  originalChecklist: { text: string; isChecked: boolean }[],
  result: PresetResult,
): RestructureAudit {
  const origCombined = [
    originalBody,
    ...originalChecklist.map((c) => `${c.isChecked ? '[x] ' : '[ ] '}${c.text}`),
  ].join('\n')
  const outCombined = [
    result.title ?? '',
    result.text ?? '',
    ...(result.items ?? []),
  ].join('\n')
  const missing: string[] = []
  let totalChecks = 0

  // 1. URLs
  const outUrls = new Set([...outCombined.matchAll(AUDIT_URL_RE)].map((m) => normalizeUrlKey(m[0])))
  const seenOrigUrls = new Set<string>()
  for (const m of origCombined.matchAll(AUDIT_URL_RE)) {
    const key = normalizeUrlKey(m[0])
    if (key && !seenOrigUrls.has(key)) {
      seenOrigUrls.add(key)
      totalChecks++
      if (!outUrls.has(key)) missing.push(`Link: ${m[0].replace(/[.,)\]]+$/, '')}`)
    }
  }

  // 2. [[Note links]]
  const outWikiLinks = new Set(
    [...outCombined.matchAll(AUDIT_LINK_RE)].map((m) => m[1].trim().replace(/\s+/g, ' ').toLowerCase()),
  )
  const seenOrigLinks = new Set<string>()
  for (const m of origCombined.matchAll(AUDIT_LINK_RE)) {
    const rawTarget = m[1].trim()
    const norm = rawTarget.replace(/\s+/g, ' ').toLowerCase()
    if (norm && !seenOrigLinks.has(norm)) {
      seenOrigLinks.add(norm)
      totalChecks++
      if (!outWikiLinks.has(norm)) missing.push(`Note link: [[${rawTarget}]]`)
    }
  }

  // 3. Emails
  const outEmails = new Set([...outCombined.matchAll(AUDIT_EMAIL_RE)].map((m) => m[0].toLowerCase()))
  const seenEmails = new Set<string>()
  for (const m of origCombined.matchAll(AUDIT_EMAIL_RE)) {
    const e = m[0].toLowerCase()
    if (!seenEmails.has(e)) {
      seenEmails.add(e)
      totalChecks++
      if (!outEmails.has(e)) missing.push(`Email: ${m[0]}`)
    }
  }

  // 4. Phone numbers
  const outDigits = outCombined.replace(/\D/g, '')
  const outPhones = new Set(
    [...outCombined.matchAll(AUDIT_PHONE_RE)].map((m) => {
      const d = m[0].replace(/\D/g, '')
      return d.length >= 10 ? d.slice(-10) : d
    }),
  )
  const seenPhones = new Set<string>()
  for (const m of origCombined.matchAll(AUDIT_PHONE_RE)) {
    const d = m[0].replace(/\D/g, '')
    if (d.length >= 8) {
      const key = d.length >= 10 ? d.slice(-10) : d
      if (!seenPhones.has(key)) {
        seenPhones.add(key)
        totalChecks++
        if (!outPhones.has(key) && !outDigits.includes(key)) missing.push(`Phone: ${m[0].trim()}`)
      }
    }
  }

  // 5. Alphanumeric IDs/codes
  const origWithoutUrls = origCombined.replace(AUDIT_URL_RE, ' ')
  const outWithoutUrls = outCombined.replace(AUDIT_URL_RE, ' ')
  const outCodes = new Set([...outWithoutUrls.matchAll(AUDIT_CODE_RE)].map((m) => m[0].toLowerCase().replace(/-/g, '')))
  const seenCodes = new Set<string>()
  for (const m of origWithoutUrls.matchAll(AUDIT_CODE_RE)) {
    const key = m[0].toLowerCase().replace(/-/g, '')
    if (key.length >= 5 && !seenCodes.has(key)) {
      seenCodes.add(key)
      totalChecks++
      if (!outCodes.has(key)) missing.push(`Code: ${m[0]}`)
    }
  }

  // 6. Significant numbers / prices / dates
  const outNums = new Set([...outWithoutUrls.matchAll(AUDIT_NUM_RE)].map((m) => m[0].replace(/,/g, '')))
  const seenNums = new Set<string>()
  for (const m of origWithoutUrls.matchAll(AUDIT_NUM_RE)) {
    const clean = m[0].replace(/,/g, '')
    if ([...seenPhones].some((p) => p.includes(clean))) continue
    if (!seenNums.has(clean)) {
      seenNums.add(clean)
      totalChecks++
      if (!outNums.has(clean)) missing.push(`Number: ${m[0]}`)
    }
  }

  // 7. Checked [x] checklist items
  const checkedOutputLines: Set<string>[] = []
  for (const m of (result.text ?? '').matchAll(/^\s*(?:[-*+]\s+)?\[[xX]\]\s*(.+)$/gm)) {
    checkedOutputLines.push(contentTokens(m[1]))
  }
  for (const raw of result.items ?? []) {
    const { text, isChecked } = parseChecklistLine(raw)
    if (isChecked) checkedOutputLines.push(contentTokens(text))
  }
  for (const item of originalChecklist.filter((c) => c.isChecked && c.text.trim())) {
    totalChecks++
    const toks = contentTokens(item.text)
    const keptDone = toks.size === 0
      ? checkedOutputLines.length > 0
      : checkedOutputLines.some((lineToks) => {
        let ov = 0
        for (const t of toks) if (lineToks.has(t)) ov++
        return ov / toks.size >= 0.6
      })
    if (!keptDone) missing.push(`Checked item: ${item.text.trim().slice(0, 60)}`)
  }

  // 8. Substantive word retention ratio for non-trivial notes
  const origWords = new Set(
    [...stripMarkdown(origWithoutUrls).toLowerCase().matchAll(AUDIT_WORD_RE)].map((m) => m[0]).filter((w) => !AUDIT_STOP.has(w)),
  )
  const outWords = new Set(
    [...stripMarkdown(outWithoutUrls).toLowerCase().matchAll(AUDIT_WORD_RE)].map((m) => m[0]).filter((w) => !AUDIT_STOP.has(w)),
  )
  if (origWords.size >= 12) {
    totalChecks++
    let kept = 0
    for (const w of origWords) if (outWords.has(w)) kept++
    if (kept / origWords.size < 0.80) {
      const dropped = [...origWords].filter((w) => !outWords.has(w)).slice(0, 5)
      missing.push(`Words possibly dropped: ${dropped.join(', ')}`)
    }
  }

  const uniqueMissing = [...new Set(missing)]
  return {
    passed: uniqueMissing.length === 0,
    missingItems: uniqueMissing,
    checkedCount: totalChecks,
    preservedCount: Math.max(0, totalChecks - uniqueMissing.length),
  }
}

export function buildRestructureFixInput(
  originalNoteText: string,
  draft: PresetResult,
  missingItems: string[],
  style: string,
): string {
  const draftText = draft.text ?? (draft.items ? draft.items.map((i) => `- ${i}`).join('\n') : '')
  return [
    'ORIGINAL NOTE (source of truth — keep EVERY detail):',
    originalNoteText,
    '',
    `PREVIOUS RESTRUCTURED DRAFT (keep this clean organisation, style: ${restructureGuidance(style)}):`,
    draftText,
    '',
    'MISSING DETAILS TO RESTORE (must ALL appear accurately in the fixed version):',
    ...missingItems.map((m) => `- ${m}`),
  ].join('\n')
}

export async function runRestructureFix(
  cfg: AiConfig,
  originalNoteText: string,
  draft: PresetResult,
  missingItems: string[],
  style: string,
  allTags: string[],
  signal?: AbortSignal,
): Promise<PresetResult> {
  const sys = buildPresetPrompt(
    presetById('restructure'),
    `${restructureGuidance(style)}. Fix the previous draft by restoring every single item listed under MISSING DETAILS TO RESTORE without dropping anything else.`,
    allTags,
  )
  const userText = buildRestructureFixInput(originalNoteText, draft, missingItems, style)
  const reply = await callModel(cfg, sys, [{ role: 'user', text: userText }], [], { json: true, signal })
  const result = parsePresetResult(reply.text)
  if (!result) throw new Error('The AI sent back an empty answer. Try again.')
  return result
}

// ---------------- Sending results on ----------------
const p2 = (n: number) => String(n).padStart(2, '0')
const calStamp = (ms: number) => { const d = new Date(ms); return `${d.getFullYear()}${p2(d.getMonth() + 1)}${p2(d.getDate())}T${p2(d.getHours())}${p2(d.getMinutes())}00` }

/**
 * A Google Calendar "new event" link for a date the AI found: it opens the event form filled in,
 * and nothing is added until the user saves it there. Android opens the calendar app's own form.
 */
export function googleCalendarUrl(what: string, startMs: number, details = '', minutes = 60): string {
  const tz = Intl.DateTimeFormat().resolvedOptions().timeZone
  const q = new URLSearchParams({ action: 'TEMPLATE', text: what || 'Reminder', dates: `${calStamp(startMs)}/${calStamp(startMs + minutes * 60_000)}` })
  if (details) q.set('details', details)
  if (tz) q.set('ctz', tz)
  return `https://calendar.google.com/calendar/render?${q.toString()}`
}

/** Opens the user's email app with the drafted subject and text. */
export function mailtoUrl(subject: string, body: string): string {
  return `mailto:?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`
}
