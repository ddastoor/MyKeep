// One-tap AI actions inside a note (the ✨ button). The model answers with a small JSON object,
// which the app shows as a preview to Replace, Insert or save as a new note. Same presets, prompt
// and JSON on Android (AiPresets.kt).
import { sortedChecklist, type Note } from '../model'
import { callModel, type AiConfig, type AiImage } from './providers'
import { localIso } from './tools'

export type PresetId =
  | 'summarize' | 'checklist' | 'grammar' | 'translate' | 'shorten' | 'expand' | 'actions' | 'dates' | 'title_tags' | 'images' | 'custom'
  | 'tone' | 'continue' | 'bilingual' | 'steps' | 'template' | 'study' | 'trip' | 'minutes' | 'debate' | 'email' | 'message'
  | 'photo_note' | 'handwriting' | 'ask_photo'

/** Sections of the ✨ list, in order. */
export type PresetGroup = 'Write' | 'Organise' | 'Create' | 'Share' | 'Photos' | 'Your own'
export const PRESET_GROUPS: PresetGroup[] = ['Write', 'Organise', 'Create', 'Share', 'Photos', 'Your own']

export type PresetInput = 'language' | 'prompt' | 'tone' | 'template'

export interface Preset {
  id: PresetId; label: string; hint: string; group: PresetGroup; instruction: string
  needsInput?: PresetInput
  /** Sends the note's photos with the request; only offered when the note has some. */
  usesImages?: boolean
}

/** Ready-made choices for the presets that ask for something. Same lists on Android. */
export const LANGUAGE_CHOICES = ['English', 'Hindi', 'Gujarati', 'Marathi', 'Spanish', 'French', 'German', 'Arabic', 'Chinese', 'Japanese']
export const TONE_CHOICES = ['Professional', 'Friendly', 'Formal', 'Casual', 'Confident', 'Polite', 'Simple']
export const TEMPLATE_CHOICES = ['Meeting notes', 'Trip plan', 'Project brief', 'Weekly plan', 'Event plan', 'Recipe', 'Bug report', 'Daily journal']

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
  { id: 'study', group: 'Create', label: 'Flashcards & quiz', hint: 'Test yourself on this note', instruction: 'Make study material from the note, using only its facts. In "text" write "## Flashcards" with 6 to 12 cards, each as a line "**Q:** question" followed by a line "A: answer"; then "## Quiz" with 5 multiple-choice questions (options a) to d)); then "## Answers" listing the quiz answers. Put a title like "Study: <topic>" in "title".' },
  { id: 'trip', group: 'Create', label: 'Trip plan', hint: 'Day-by-day itinerary, packing & bookings', instruction: 'Turn the travel details in the note into a trip plan. In "text" write a day-by-day itinerary ("### Day 1 · <date> · <place>", then times and plans as "- " bullets). In "items" put the packing list and then the bookings still to make (start those with "Book: "). Put "Trip: <destination>" in "title". Add "reminders" for departures and bookings that have dates.' },
  { id: 'minutes', group: 'Create', label: 'Meeting minutes', hint: 'Decisions, owners and dates, voice notes too', instruction: 'Turn the meeting in the note and its voice-recording transcripts into minutes. In "text" write "## Summary" (two or three lines), "## Decisions" (bullets), "## Action items" as a Markdown table with the columns Action, Owner and Due, and "## Open questions". Use "?" for an unknown owner or date. Put "Minutes: <topic>" in "title". Add "reminders" for action items that have a due date. If the note has no meeting in it, say so in "message".' },
  { id: 'debate', group: 'Create', label: 'Argue both sides', hint: 'For and against a decision you\'re weighing', instruction: 'The note is about a decision the user is weighing. In "text" write "## For" and "## Against", each with the 3 to 6 strongest arguments (add ones the note does not mention and mark them "(new)"), then "## Questions to settle" and "## Leaning": one or two lines on which way the arguments lean and why. Be fair to both sides.' },
  { id: 'email', group: 'Share', label: 'Draft an email', hint: 'A polished email from the note', instruction: 'Write a polished, ready-to-send email based on the note. Put the subject line in "title" and the email itself (greeting, short paragraphs, sign-off; no subject line, no Markdown) in "text".' },
  { id: 'message', group: 'Share', label: 'Draft a WhatsApp message', hint: 'Short and friendly, ready to send', instruction: 'Write a short, friendly chat message (for WhatsApp) based on the note, ready to send. Plain text, no Markdown headings; short lines; a couple of emoji are fine. Put it in "text".' },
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

/** What the model sees of the note: title, text (or the selected part), list, tags and attachment text. */
export function noteForPrompt(n: Note, tagNames: string[], selection?: string): string {
  const lines = [`Title: ${n.title || '(none)'}`]
  if (selection) lines.push('Selected text (work on this part only):', selection)
  else {
    if (n.body.trim()) lines.push('Text:', n.body)
    const items = sortedChecklist(n)
    if (items.length) lines.push('Checklist:', ...items.map((c) => `${'  '.repeat(c.indentLevel)}[${c.isChecked ? 'x' : ' '}] ${c.text}`))
    const extra = n.attachments.filter((a) => a.transcript.trim() || a.caption.trim())
    if (extra.length) lines.push('Attachments:', ...extra.map((a) => `- ${a.type.toLowerCase()}: ${[a.caption, a.transcript].filter((x) => x.trim()).join(' — ')}`))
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
  const reply = await callModel(cfg, buildPresetPrompt(preset, input, allTags), [{ role: 'user', text: noteText, images }], [], { json: true, signal })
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
