// The assistant's loop: send the conversation, run the tools the model asks for, send their
// results back, and repeat until the model answers in words. Same loop on Android (AiAgent.kt).
import { callModel, type AiConfig, type AiImage, type AiMessage } from './providers'
import { actionPresets } from './actions'
import { TOOLS, emptyEffects, localIso, runTool, type Confirm, type NotesPort, type TurnEffects } from './tools'

/** At most this many model calls per user message, so a confused model can't loop forever. */
export const MAX_ROUNDS = 20

export function systemPrompt(now = Date.now(), context?: { noteId: string; title: string }, selected: { noteId: string; title: string }[] = []): string {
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
    '- For a request with several steps or bulk changes, or one you can only partly do with your tools, first find what you need, then call plan_steps once with every step marked doable or not, before changing anything. Never quietly skip a step or say it worked when it didn\'t. If there is a close alternative you can do (for example a note with an email draft instead of sending it), offer it as the workaround. Say what\'s missing in one plain line, never "unsupported function".',
    '- To combine notes use merge_notes, to break one up use split_note, and to move list items, text or images between notes use move_items: they keep ticks, images and history. The app asks the user to approve each one, so don\'t ask first in words. If the user says no, stop and say nothing changed.',
    '- To summarise or combine several notes into one new note in your own words, read them with get_note, then call summarize_notes; it asks the user whether to keep the originals, so don\'t ask in words.',
    '- To read many notes at once (for example to reflect on, summarise or compare them), call search_notes with full_text: true instead of get_note on each one. Daily journal entries: search_notes with journal: true; "the past week" is days: 7.',
    '- Search smartly, in as few steps as you can: put related words and synonyms in one search_notes query joined by OR (for "doctors" try "doctor OR dr OR physician OR clinic OR hospital OR dentist", plus any specialist words), and use filters such as has_phone: true for phone numbers. If words find nothing, list the candidates with filters only and full_text: true and judge them yourself. Then call show_notes with every match and answer.',
    '- If nothing matches, say so plainly (for example "You have no journal entries from the past week"), and suggest what the user could do.',
    '- To find duplicate or near-duplicate notes (or notes that belong together), call organize_overview FIRST — it scans every note in one step and returns duplicate_groups and related_groups with snippets. Don\'t call get_note one by one across your notes; only call get_note if a snippet isn\'t enough. If both lists are empty, say plainly that no duplicates were found (and offer to open the Duplicates screen to lower the threshold).',
    '- Reorganising: tags nest as Parent/Child. Use tag_tools (create, rename, move, merge, delete) and tag_notes (add, remove, clear) for bulk changes; search_notes with untagged true finds notes without tags. To reorganise or suggest a reorganisation, call organize_overview, read what you need, then propose concrete steps with plan_steps (for example "Merge the tag Recipe into Cooking", "Put Work and Home under Life", "Tag 12 untagged notes with Travel", "Combine the 3 Paris notes"). The user can untick steps: do only do_now, then say briefly what changed.',
    '- Ask before moving more than 3 notes to the trash or replacing a note\'s whole text, unless the user clearly asked for exactly that.',
    '- Keep replies short: a sentence or two on what you found or did. The user can undo all your changes with the Undo button under your reply.',
    '- If the user asks something that isn\'t about their notes, just answer it.',
    ...(context ? ['', `The user opened you from the note "${context.title}" (id ${context.noteId}); "this note" means that one.`] : []),
    ...(selected.length ? ['', `For this message the user selected ${selected.length === 1 ? 'this note' : `these ${selected.length} notes`}: ${selected.map((x) => `"${x.title || 'Untitled'}" (id ${x.noteId})`).join(', ')}. "These", "them", "the selected notes" and "all this" mean exactly these notes.`] : []),
  ].join('\n')
}

export interface TurnResult {
  /** The new messages to keep in the conversation (user message, tool rounds, final answer). */
  messages: AiMessage[]
  reply: string
  effects: TurnEffects
  /** Set when a fallback model answered because the chosen one was busy. */
  answeredBy?: string
  /** True when the backup key answered because the main key had run out of credits or quota. */
  usedBackupKey?: boolean
  /** Set when the turn ended without a real answer: why, in plain words. The app offers Retry. */
  incomplete?: string
}

/** Sent with the last allowed round so the model answers from what it has instead of calling more tools. */
export const WRAP_UP = 'You have used every tool step for this message. Do not call any more tools. Answer now from what you found so far, and say briefly what you could not check.'
export const STEPS_RAN_OUT = 'I ran out of steps before I could answer. Try again, or ask about fewer notes at a time.'
export const EMPTY_REPLY = 'The AI sent back an empty answer. Try again.'

/** Runs one user message through the model and the tools. */
export async function runTurn(
  cfg: AiConfig, history: AiMessage[], text: string, port: NotesPort,
  opts: { images?: AiImage[]; signal?: AbortSignal; onStep?: (label: string) => void; context?: { noteId: string; title: string }; now?: number; confirm?: Confirm; selected?: { noteId: string; title: string }[] } = {},
): Promise<TurnResult> {
  const system = systemPrompt(opts.now ?? Date.now(), opts.context, opts.selected)
  const added: AiMessage[] = [{ role: 'user', text, ...(opts.images?.length ? { images: opts.images } : {}) }]
  const fx = emptyEffects()
  let answeredBy: string | undefined
  let usedBackupKey = false
  const extra = () => ({ ...(answeredBy ? { answeredBy } : {}), ...(usedBackupKey ? { usedBackupKey } : {}) })
  for (let round = 0; round < MAX_ROUNDS; round++) {
    const last = round === MAX_ROUNDS - 1
    // Images are only sent with the message they came with; later turns just keep the words.
    const convo = [...history.map(stripImages), ...added]
    const reply = await callModel(cfg, last ? `${system}\n\n${WRAP_UP}` : system, convo, TOOLS, { signal: opts.signal, allowTools: !last })
    if (reply.model && reply.model !== cfg.model) answeredBy = reply.model
    if (reply.usedBackupKey) usedBackupKey = true
    const text = reply.text.trim()
    if (last && reply.toolCalls.length) {
      // Out of steps: keep whatever the model said, and don't leave a tool call without its result.
      const answer = text || (fx.actions.length ? 'Done.' : STEPS_RAN_OUT)
      added.push({ role: 'model', text: answer, toolCalls: [] })
      return { messages: added, reply: answer, effects: fx, ...extra(), ...(text || fx.actions.length ? {} : { incomplete: STEPS_RAN_OUT }) }
    }
    added.push({ role: 'model', text: reply.text, toolCalls: reply.toolCalls, raw: reply.raw, provider: cfg.provider, ...(reply.model ? { model: reply.model } : {}) })
    if (!reply.toolCalls.length) {
      const empty = !text && !fx.actions.length && !fx.sources.length
      return { messages: added, reply: empty ? EMPTY_REPLY : text, effects: fx, ...extra(), ...(empty ? { incomplete: EMPTY_REPLY } : {}) }
    }
    const results = []
    for (const call of reply.toolCalls) {
      opts.onStep?.(stepLabel(call.name))
      results.push({ id: call.id, name: call.name, result: await runTool(call, port, fx, opts.confirm) })
    }
    added.push({ role: 'tool', results })
  }
  // Not reached: the last round always returns.
  return { messages: added, reply: STEPS_RAN_OUT, effects: fx, ...extra(), incomplete: STEPS_RAN_OUT }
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
    case 'organize_overview': return 'Scanning for duplicates and groups…'
    case 'organize_notes': return 'Organising…'
    case 'merge_notes': return 'Merging notes…'
    case 'split_note': return 'Splitting a note…'
    case 'move_items': return 'Moving items…'
    case 'plan_steps': return 'Planning…'
    case 'checklist_tools': return 'Tidying a checklist…'
    case 'note_tools': return 'Working on notes…'
    case 'tag_tools': return 'Changing a tag…'
    case 'trash_tools': return 'Emptying the trash…'
    case 'note_history': return 'Looking at the history…'
    case 'open_screen': return 'Opening…'
    case 'template_tools': return 'Using templates…'
    case 'repeat_tools': return 'Setting a repeat…'
    case 'replace_text': return 'Finding and replacing…'
    case 'daily_note': return 'Opening today\'s daily note…'
    case 'habit_tools': return 'Checking your habits…'
    case 'journal_entry': return 'Opening your journal…'
    case 'random_note': return 'Picking a note…'
    case 'pin_in_tag': return 'Pinning…'
    case 'when_done': return 'Setting when done…'
    case 'snooze_reminder': return 'Snoozing…'
    case 'set_cover': return 'Setting the cover…'
    case 'saved_searches': return 'Saved searches…'
    case 'app_settings': return 'Changing settings…'
    case 'sync_now': return 'Syncing…'
    case 'place_reminder': return 'Setting the place…'
    case 'shared_lists': return 'Checking shared lists…'
    case 'summarize_notes': return 'Writing the summary…'
    case 'filter_by_color': return 'Filtering by colour…'
    case 'open_capture': return 'Opening capture…'
    case 'export_notes': return 'Preparing export…'
    case 'lock_screen': return 'Updating lock-screen notes…'
    case 'text_cleanup': return 'Tidying text…'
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

/** The prompt library: presets grouped by what they help with. Picking one sends it; one that ends in "…" goes into the box to finish first. Same list on Android (AiAgent.PROMPT_LIBRARY). */
export const PROMPT_LIBRARY: { id: string; group: string; icon: string; prompts: string[] }[] = [
  { id: "plan", group: "Plan my day", icon: "event", prompts: [
    "What do I have to do this week?",
    "What's due today or overdue?",
    "Give me a daily briefing: reminders, open to-dos and what I wrote recently",
    "Collect every unticked to-do from my notes into one checklist",
    "Make a plan for my week from my notes and to-dos",
    "What did I say I would do but never finished?",
  ] },
  { id: "find", group: "Find & recall", icon: "search", prompts: [
    "Find my notes about travel and show them",
    "What did I write most recently?",
    "Show my pinned notes",
    "Find notes with phone numbers, addresses or links and show them",
    "What did I write about last month?",
    "Find notes that look like duplicates of each other",
  ] },
  { id: "summarise", group: "Summarise", icon: "sparkle", prompts: [
    "Summarise my meeting notes from this month",
    "Summarise everything I wrote this week",
    "What topics do I write about most?",
    "Pull out the key decisions from my meeting notes",
    "What ideas have I noted but not acted on?",
    "Summarise my latest note in three bullet points",
  ] },
  { id: "organise", group: "Organise & tidy", icon: "label", prompts: [
    "Tag all my recipe notes with Cooking",
    "Suggest tags for my untagged notes and add them",
    "Archive notes I haven't changed in over a year",
    "Pin my three most important notes",
    "Move empty or near-empty notes to the trash",
    "Tag my shopping and grocery notes with Shopping",
  ] },
  { id: "reorganise", group: "Reorganise", icon: "shuffle", prompts: [
    "Suggest a reorganisation of my notes and tags",
    "Tag my untagged notes, using my existing tags where they fit",
    "Merge tags that mean the same thing",
    "Group my tags under a few parent tags",
    "Split my biggest tag into sub-tags",
    "Remove tags I no longer use",
    "Find notes that belong together and combine them",
    "Find long notes that cover several topics and split them",
    "Restructure my note \"…\" into clean sections without losing any facts, links, numbers or details",
    "Move all notes tagged … under a new sub-tag",
    "Take all tags off the notes tagged …",
  ] },
  { id: "create", group: "Create", icon: "add", prompts: [
    "Make a packing list for a 3-day beach trip",
    "Make a grocery list for a week of healthy dinners",
    "Make a checklist for moving house",
    "Plan a 3-day weekend trip itinerary as a note",
    "Write a meal plan for this week as a note",
    "Start a journal entry for today with a few reflection questions",
  ] },
  { id: "reminders", group: "Reminders", icon: "alarm", prompts: [
    "Remind me tomorrow at 8 to call the bank",
    "Remind me tonight at 9 to plan tomorrow",
    "Remind me on Friday at 5 to review my week",
    "Which reminders do I have coming up?",
    "Add reminders to my notes that mention a date or deadline",
    "Clear reminders that are already in the past",
  ] },
  { id: "rewrite", group: "Rewrite", icon: "edit", prompts: [
    "Fix the spelling and grammar in my latest note",
    "Turn my latest note into a checklist of action items",
    "Translate my latest note into Spanish as a new note",
    "Make a 5-question quiz from my latest note",
    "Rewrite my latest note to be shorter and clearer",
    "Turn my latest meeting note into a follow-up email draft",
  ] },
  { id: "home", group: "Home & money", icon: "cart", prompts: [
    "Plan a week of meals from my recipe notes, with a shopping list, as a new note",
    "Check my expense notes: totals by category and where I'm overspending",
    "Compare the prices I've noted for the same items and show where it's cheapest",
    "Find bills in my notes that are due soon and add reminders",
    "Find warranty, passport and insurance dates in my notes and remind me before they expire",
    "Which home and car services are due? Check my maintenance notes and add reminders",
    "Make a packing list for my next trip from what I packed on past trips",
  ] },
  { id: "people", group: "People & family", icon: "group", prompts: [
    "What do I know about …",
    "Suggest gift ideas from what my notes say about …",
    "Whose birthdays are coming up, and what gift ideas do my notes suggest?",
    "Find promises like \"I'll get back to you\" in my notes and remind me to follow up",
    "Turn my latest school circular into dates, reminders and a checklist",
    "Summarise the books and movies I've logged and suggest what to read or watch next",
  ] },
  { id: "reflect", group: "Reflect & review", icon: "journal", prompts: [
    "Reflect gently on my journal notes from the past week: mood, themes and one small suggestion",
    "Ask me a journaling question for today and start a journal note for it",
    "Suggest notes to archive because they're done or out of date, and ask before archiving",
    "Write my year in review from this year's notes: highlights, goals and what I learned, as a new note",
    "Explain my latest note in simpler words",
    "Break my latest idea note into milestones and a checklist",
    "Turn the pros and cons in my latest note into a scored decision table",
  ] },
  // One preset for every action the assistant can take (testdata/ai-actions.json).
  { id: "actions", group: "Every app action", icon: "hub", prompts: actionPresets() },
]

/** A library prompt that ends in "…" needs a name or topic: it goes into the box instead of being sent. */
export function needsCompletion(prompt: string): boolean { return prompt.endsWith('…') }

/** Prompted journaling (AI idea 39): one question a day, shown on the assistant's start screen. Same list on Android (AiAgent.JOURNAL_QUESTIONS). */
export const JOURNAL_QUESTIONS = [
  "What made you smile today?",
  "What is one thing you are grateful for right now, and why?",
  "What drained your energy today, and what gave you energy?",
  "What is something you learned this week?",
  "Who did you enjoy spending time with recently?",
  "What is a small win you had today?",
  "What is on your mind that you haven't said out loud?",
  "What would make tomorrow a good day?",
  "What are you looking forward to this month?",
  "What is something you would like to let go of?",
  "When did you feel most like yourself this week?",
  "What is a worry you can set down for today?",
  "What did you do today that your future self will thank you for?",
  "What is a habit you would like to build, and what is the first tiny step?",
  "What is something kind someone did for you recently?",
  "What is something kind you could do for someone tomorrow?",
  "What surprised you today?",
  "What is a decision you are putting off, and what is holding you back?",
  "How did you look after your body today?",
  "What is a place that makes you feel calm?",
  "What would you tell yourself from a year ago?",
  "What are three words that describe today?",
  "What is a goal you are proud of making progress on?",
  "What challenged you today, and how did you handle it?",
  "What is a memory you would like to keep from this week?",
  "What is something you are curious about lately?",
  "Who would you like to reconnect with?",
  "What does a perfect ordinary day look like for you?",
  "What is one thing you can simplify this week?",
  "What are you proud of that nobody else noticed?",
  "What did you read, watch or hear lately that stayed with you?",
  "How are you really feeling right now?",
  "What boundary would make your life easier?",
  "What is something you want more of in your life?",
  "What is something you want less of in your life?",
  "If today had a title, what would it be?",
  "What is a fear that turned out smaller than you expected?",
  "What would you do this weekend if nothing was required of you?",
  "What is a skill you would love to learn, and why?",
  "What did you notice today that you usually miss?",
]

/** Today's question: the same all day, a different one tomorrow. */
export function journalQuestion(now = Date.now()): string {
  const d = new Date(now)
  const day = Math.floor((Date.UTC(d.getFullYear(), d.getMonth(), d.getDate())) / 86_400_000)
  return JOURNAL_QUESTIONS[day % JOURNAL_QUESTIONS.length]
}

/** A reply as it should be read aloud in voice mode: no Markdown marks, links or emoji clutter. */
export function speakable(text: string): string {
  return text
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/\[([^\]]+)\]\([^)]*\)/g, '$1')
    .replace(/^\s*#{1,6}\s+/gm, '')
    .replace(/^\s*[-*•]\s+/gm, '')
    .replace(/^\s*\|.*\|\s*$/gm, '')
    .replace(/[*_`~]/g, '')
    .replace(/\n{2,}/g, '\n')
    .trim()
}
