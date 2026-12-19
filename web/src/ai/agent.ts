// The assistant's loop: send the conversation, run the tools the model asks for, send their
// results back, and repeat until the model answers in words. Same loop on Android (AiAgent.kt).
import { callModel, type AiConfig, type AiImage, type AiMessage } from './providers'
import { TOOLS, emptyEffects, localIso, runTool, type NotesPort, type TurnEffects } from './tools'

/** At most this many model calls per user message, so a confused model can't loop forever. */
export const MAX_ROUNDS = 8

export function systemPrompt(now = Date.now(), context?: { noteId: string; title: string }): string {
  const d = new Date(now)
  const weekday = d.toLocaleDateString('en-US', { weekday: 'long' })
  const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || 'local time'
  return [
    'You are the assistant inside MyKeep, the user\'s notes app. With the tools you can search, read, create and change the user\'s notes, tags, checklists and reminders.',
    `Now it is ${weekday} ${localIso(now).replace('T', ' ')} (${tz}).`,
    '',
    'How to work:',
    '- Answer in the language the user writes in. Notes can be in any language: when a search finds nothing, search again with synonyms or a translation.',
    '- Act with the tools; never just describe what you would do. To answer questions about the notes, search first and read the notes you need.',
    '- When the user asks to find, list or see notes, call show_notes with the ones that match.',
    '- Use only note ids that came from tool results.',
    '- Reminder times are the user\'s local time, YYYY-MM-DDTHH:MM. "Morning" means 09:00, "afternoon" 14:00, "evening" 18:00 unless the user says otherwise.',
    '- Locked notes are private and hidden from you. If asked about them, say they are locked.',
    '- Ask before moving more than 3 notes to the trash or replacing a note\'s whole text, unless the user clearly asked for exactly that.',
    '- Keep replies short: a sentence or two on what you found or did. The user can undo all your changes with the Undo button under your reply.',
    '- If the user asks something that isn\'t about their notes, just answer it.',
    ...(context ? ['', `The user opened you from the note "${context.title}" (id ${context.noteId}); "this note" means that one.`] : []),
  ].join('\n')
}

export interface TurnResult {
  /** The new messages to keep in the conversation (user message, tool rounds, final answer). */
  messages: AiMessage[]
  reply: string
  effects: TurnEffects
}

/** Runs one user message through the model and the tools. */
export async function runTurn(
  cfg: AiConfig, history: AiMessage[], text: string, port: NotesPort,
  opts: { images?: AiImage[]; signal?: AbortSignal; onStep?: (label: string) => void; context?: { noteId: string; title: string }; now?: number } = {},
): Promise<TurnResult> {
  const system = systemPrompt(opts.now ?? Date.now(), opts.context)
  const added: AiMessage[] = [{ role: 'user', text, ...(opts.images?.length ? { images: opts.images } : {}) }]
  const fx = emptyEffects()
  for (let round = 0; round < MAX_ROUNDS; round++) {
    // Images are only sent with the message they came with; later turns just keep the words.
    const convo = [...history.map(stripImages), ...added]
    const reply = await callModel(cfg, system, convo, TOOLS, { signal: opts.signal })
    added.push({ role: 'model', text: reply.text, toolCalls: reply.toolCalls, raw: reply.raw, provider: cfg.provider })
    if (!reply.toolCalls.length) return { messages: added, reply: reply.text.trim(), effects: fx }
    const results = []
    for (const call of reply.toolCalls) {
      opts.onStep?.(stepLabel(call.name))
      results.push({ id: call.id, name: call.name, result: await runTool(call, port, fx) })
    }
    added.push({ role: 'tool', results })
  }
  const fallback = fx.actions.length ? 'Done.' : 'I couldn\'t finish that. Try asking in a simpler way.'
  added.push({ role: 'model', text: fallback, toolCalls: [] })
  return { messages: added, reply: fallback, effects: fx }
}

function stripImages(m: AiMessage): AiMessage {
  return m.role === 'user' && m.images?.length ? { role: 'user', text: m.text } : m
}

export function stepLabel(tool: string): string {
  switch (tool) {
    case 'search_notes': return 'Searching your notes…'
    case 'get_note': return 'Reading a note…'
    case 'list_tags': return 'Looking at your tags…'
    case 'create_note': return 'Creating a note…'
    case 'update_note': return 'Updating a note…'
    case 'tag_notes': return 'Tagging…'
    case 'set_reminder': return 'Setting a reminder…'
    case 'organize_notes': return 'Organising…'
    default: return 'Working…'
  }
}

/** Ideas shown on an empty chat, to show what the assistant can do. */
export const STARTER_PROMPTS = [
  'What do I have to do this week?',
  'Find my notes about travel and show them',
  'Make a packing list for a 3-day beach trip',
  'Remind me tomorrow at 8 to call the bank',
  'Tag all my recipe notes with Cooking',
  'Summarise my meeting notes from this month',
]
