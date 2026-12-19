// One-tap AI actions inside a note (the ✨ button). The model answers with a small JSON object,
// which the app shows as a preview to Replace, Insert or save as a new note. Same presets, prompt
// and JSON on Android (AiPresets.kt).
import { sortedChecklist, type Note } from '../model'
import { callModel, type AiConfig, type AiImage } from './providers'
import { localIso } from './tools'

export type PresetId = 'summarize' | 'checklist' | 'grammar' | 'translate' | 'shorten' | 'expand' | 'actions' | 'dates' | 'title_tags' | 'images' | 'custom'

export interface Preset { id: PresetId; label: string; hint: string; needsInput?: 'language' | 'prompt'; instruction: string }

export const PRESETS: Preset[] = [
  { id: 'summarize', label: 'Summarise', hint: 'The key points in a few bullets', instruction: 'Summarise the note as a short list of key points ("- " bullets) in "text". Keep every important fact, name, number and date.' },
  { id: 'checklist', label: 'Make a checklist', hint: 'Turn the text into tickable items', instruction: 'Turn the note into a checklist: put each task or item as a short entry in "items". Keep the order. Leave out headings and filler.' },
  { id: 'grammar', label: 'Fix spelling & grammar', hint: 'Same words, mistakes fixed', instruction: 'Fix spelling, grammar and punctuation. Keep the meaning, tone, language, line breaks and Markdown. Put the corrected text in "text" (or corrected list entries in "items" for a checklist).' },
  { id: 'translate', label: 'Translate', hint: 'Into the language you pick', needsInput: 'language', instruction: 'Translate the note into {input}. Keep the Markdown and line breaks. Put the translation in "text" (and list entries in "items" for a checklist) and the translated title in "title".' },
  { id: 'shorten', label: 'Make it shorter', hint: 'Tighter, nothing important lost', instruction: 'Rewrite the note about half as long, keeping every important fact. Put it in "text" (or "items" for a checklist).' },
  { id: 'expand', label: 'Make it clearer', hint: 'Fuller sentences, nothing invented', instruction: 'Rewrite the note in clear, complete sentences with a tidy structure. Do not add facts that are not in the note. Put it in "text".' },
  { id: 'actions', label: 'Pull out to-dos', hint: 'A checklist of every task, voice notes too', instruction: 'Find every task, to-do or action item in the note, its voice-note transcripts and attachment text. Put each as a short entry in "items". If there are none, say so in "message".' },
  { id: 'dates', label: 'Find dates & reminders', hint: 'Spot deadlines and set reminders', instruction: 'Find every date, deadline or appointment in the note. For each, add an entry to "reminders" with "what" (a few words) and "at" (local time, YYYY-MM-DDTHH:MM; use 09:00 when no time is given; resolve words like "next Friday" against today). If there are none, say so in "message".' },
  { id: 'title_tags', label: 'Suggest title & tags', hint: 'A clear title and 1 to 3 tags', instruction: 'Suggest a short, specific title in "title" and 1 to 3 tags in "tags". Prefer tags the user already has: {tags}.' },
  { id: 'images', label: 'Read text from images', hint: 'Receipts, handwriting, whiteboards', instruction: 'Read all the text in the attached images, including handwriting. Put it in "text", tidied into lines and Markdown (a receipt as a list of items with prices and the total). Put a short title in "title".' },
  { id: 'custom', label: 'Your own prompt', hint: 'Tell the AI what to do', needsInput: 'prompt', instruction: '{input}' },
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
