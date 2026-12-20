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

/** The prompt library: presets grouped by what they help with. Picking one sends it. Same list on Android (AiAgent.PROMPT_LIBRARY). */
export const PROMPT_LIBRARY: { group: string; icon: string; prompts: string[] }[] = [
  { group: "Plan my day", icon: "event", prompts: [
    "What do I have to do this week?",
    "What's due today or overdue?",
    "Give me a daily briefing: reminders, open to-dos and what I wrote recently",
    "Collect every unticked to-do from my notes into one checklist",
    "Make a plan for my week from my notes and to-dos",
    "What did I say I would do but never finished?",
  ] },
  { group: "Find & recall", icon: "search", prompts: [
    "Find my notes about travel and show them",
    "What did I write most recently?",
    "Show my pinned notes",
    "Find notes with phone numbers, addresses or links and show them",
    "What did I write about last month?",
    "Find notes that look like duplicates of each other",
  ] },
  { group: "Summarise", icon: "sparkle", prompts: [
    "Summarise my meeting notes from this month",
    "Summarise everything I wrote this week",
    "What topics do I write about most?",
    "Pull out the key decisions from my meeting notes",
    "What ideas have I noted but not acted on?",
    "Summarise my latest note in three bullet points",
  ] },
  { group: "Organise & tidy", icon: "label", prompts: [
    "Tag all my recipe notes with Cooking",
    "Suggest tags for my untagged notes and add them",
    "Archive notes I haven't changed in over a year",
    "Pin my three most important notes",
    "Move empty or near-empty notes to the trash",
    "Tag my shopping and grocery notes with Shopping",
  ] },
  { group: "Create", icon: "add", prompts: [
    "Make a packing list for a 3-day beach trip",
    "Make a grocery list for a week of healthy dinners",
    "Make a checklist for moving house",
    "Plan a 3-day weekend trip itinerary as a note",
    "Write a meal plan for this week as a note",
    "Start a journal entry for today with a few reflection questions",
  ] },
  { group: "Reminders", icon: "alarm", prompts: [
    "Remind me tomorrow at 8 to call the bank",
    "Remind me tonight at 9 to plan tomorrow",
    "Remind me on Friday at 5 to review my week",
    "Which reminders do I have coming up?",
    "Add reminders to my notes that mention a date or deadline",
    "Clear reminders that are already in the past",
  ] },
  { group: "Rewrite", icon: "edit", prompts: [
    "Fix the spelling and grammar in my latest note",
    "Turn my latest note into a checklist of action items",
    "Translate my latest note into Spanish as a new note",
    "Make a 5-question quiz from my latest note",
    "Rewrite my latest note to be shorter and clearer",
    "Turn my latest meeting note into a follow-up email draft",
  ] },
]
