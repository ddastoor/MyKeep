// The app actions the AI assistant can take, as tools the model calls. The same tools, with the
// same names, arguments and results, are in the Android app (com.example.ai.AiTools).
//
// Private notes (vault-locked or with their own password) are never searchable, readable or
// changeable here: the model doesn't even learn their titles. Every change is recorded so the
// whole turn can be undone with one tap.
import { isPrivate, newChecklistItem, noteColor, NOTE_COLORS, sortedChecklist, type Attachment, type ChecklistItem, type Note, type NoteTemplate, type NoteVersion, type Tag } from '../model'
import { encodeRecurrence, findDuplicates, nextResetAfter, uncheckMarkdownTasks, type Recurrence } from '../domain/notes'
import { dayKey, fullText, habitDays, isJournal, habitStats, HABIT_FINGERPRINT, isHabit, toggleHabitDay, tokenize } from '../domain/insights'
import { combine, suggest } from '../domain/mergeSuggestions'
import { COVER_GRADIENTS } from '../domain/insights'
import { applyMathResult, cleanBlankLines, convertListStyle, deduplicateLines, detectInText, sortLines } from '../domain/productivity'
import type { SavedSearch } from '../domain/timeSavers'
import type { ToolCall, ToolSpec } from './providers'

/** What the tools need from the app; the web binds it to the store (see storePort.ts). */
export interface NotesPort {
  /** Every note, with private ones still sealed (they are skipped). */
  notes(): Note[]
  tags(): Tag[]
  tagPath(tagId: string): string
  create(partial: Partial<Note>, label: string): Promise<Note>
  save(note: Note, label: string): Promise<void>
  ensureTag(path: string): Promise<Tag | null>
  /** Keeps the note's current state in its history before the AI changes it. */
  snapshot(note: Note, label: string): Promise<void>
  /** Merges [otherIds] into [primaryId] (text, list, tags, attachments); the others go to Trash. */
  merge(primaryId: string, otherIds: string[]): Promise<void>
  /** Copies attachments (and their files) for a new note; the originals keep theirs. */
  copyAttachments(attachments: Attachment[]): Promise<Attachment[]>
  /**
   * True for a locked note the AI may use: only when the user switched on "Include locked notes"
   * and the note is unlocked right now (vault PIN, or the note's own password this session).
   */
  canUsePrivate?(note: Note): boolean
  /** Deletes notes for good, with their files and history. */
  deleteForever(ids: string[]): Promise<void>
  updateTag(id: string, patch: { name?: string; parentId?: string | null }): Promise<void>
  /** Deletes a tag; its notes keep the rest of their tags and its sub-tags move up a level. */
  deleteTag(id: string): Promise<void>
  /** A note's saved versions, newest first. */
  versions(noteId: string): Promise<NoteVersion[]>
  templates(): NoteTemplate[]
  saveTemplate(t: NoteTemplate): Promise<void>
  deleteTemplate(id: string): Promise<void>
  /** Today's daily note, made (with yesterday's unticked items) when there's none yet. */
  dailyNote(): Promise<{ id: string; created: boolean }>
  /** Today's journal entry, made with today's question when there's none yet. */
  journal(): Promise<{ id: string; created: boolean }>
  /** Pins or unpins a note at the top of one tag's list. */
  togglePinInTag(noteId: string, tagId: string): Promise<void>
  /** What happens when the note is done (KEEP, ARCHIVE or SELF_DESTRUCT), and an optional end date. */
  setWhenDone(id: string, choice: 'KEEP' | 'ARCHIVE' | 'SELF_DESTRUCT', expiresAt: number | null): Promise<void>
  /** Mark done now: the note's when-done action runs (archive, countdown, or nothing). */
  markDone(id: string): Promise<void>
  /** Puts a note's when-done state (choice, end date, done, countdown) back as in [before]. */
  restoreWhenDone(before: Note): Promise<void>
  savedSearches(): SavedSearch[]
  setSavedSearches(list: SavedSearch[]): Promise<void>
  /** App settings the assistant may change, by the names in SETTINGS, with values as text. */
  settings(): Record<string, string>
  setSetting(name: string, value: string): Promise<void>
  /** Syncs with Google Drive now; returns a short result ("Synced", or what's wrong). */
  syncNow(): Promise<string>
  /** Live shared lists: the note, who it's shared with, and whether this account started it. */
  sharedLists(): { noteId: string; sharedWith: string; isOwner: boolean }[]
  /** Stops a live shared list on every device; the note and the Drive file stay. */
  stopSharing(noteId: string): Promise<void>
  /** Syncs one shared list (or all with no id); returns a short result. */
  syncShared(noteId: string | null): Promise<string>
  /** Exports notes as a JSON backup or Markdown .zip; returns a short status. */
  exportNotes?(format: 'json_backup' | 'markdown_zip'): Promise<string>
  /** True on Android phones that support lock-screen pinned notes (false on web). */
  supportsLockScreen?(): boolean
  /** Pins or unpins a note on the lock screen (phone only). */
  setLockScreen?(noteId: string, pinned: boolean): Promise<void>
}

/** A change the user approves before it happens (merge, split, move). */
export interface Approval {
  title: string
  lines: string[]
  /** A plan's button says "Run the doable steps"; other approvals say "Apply". */
  kind?: 'change' | 'plan' | 'question'
  /** For a plan: which lines can be ticked (steps that can run). */
  pickable?: boolean[]
  /** For a plan: which lines the user left ticked (filled in by the card; all ticked when absent). */
  picked?: boolean[]
  /** Button labels for a question (e.g. "Move them to Trash" / "Keep them"). */
  yes?: string
  no?: string
}
/** Asks the user; resolves true to go ahead. Without one, changes go ahead (tests, scripts). */
export type Confirm = (a: Approval) => Promise<boolean>

export interface TurnEffects {
  /** Notes to show under the reply, in order. */
  sources: string[]
  /** Short lines describing what changed, e.g. "Created “Packing list”". */
  actions: string[]
  /** Note states before this turn changed them (first snapshot per note). */
  before: Note[]
  /** Notes this turn created. */
  created: string[]
  /** A note the assistant asked the app to open. */
  open?: string
  /** A screen the assistant asked the app to show (see SCREENS). */
  screen?: string
  /** A note colour filter the assistant asked the Notes screen to apply ('' clears it). */
  colorFilter?: string
  /** A capture flow the assistant asked the app to open (see CAPTURE_ACTIONS). */
  capture?: string
  /** Lock-screen pin states before this turn changed them (noteId -> wasPinned). */
  lockScreenBefore?: Record<string, boolean>
  /** Tags as they were before this turn renamed or moved them. */
  tagsBefore?: Tag[]
  /** Things this turn did that Undo can't take back (deletions). */
  permanent?: string[]
  /** Templates this turn saved (Undo deletes them). */
  templatesCreated?: string[]
  /** Pins in tags this turn toggled (Undo toggles them back). */
  pinToggles?: { noteId: string; tagId: string }[]
  /** Tags this turn deleted (merged away), with their path, so Undo can make them again. */
  tagsDeleted?: { tag: Tag; path: string }[]
  /** Tags this turn made; Undo removes them again when nothing uses them. */
  tagsCreated?: string[]
  /** Saved searches as they were before this turn changed them. */
  searchesBefore?: SavedSearch[]
  /** Settings as they were before this turn changed them. */
  settingsBefore?: Record<string, string>
  /** Steps the app can't do yet, for the AI wish list. */
  wishes: string[]
  /** The user approved a plan this turn, so its merge, split and move steps don't ask again. */
  planApproved?: boolean
}
export const emptyEffects = (): TurnEffects => ({ sources: [], actions: [], before: [], created: [], wishes: [] })

const colorKeys = NOTE_COLORS.map((c) => c.key)
/** Screens the assistant can open; the same names on Android. */
export const SCREENS = ['notes', 'reminders', 'archive', 'trash', 'tags', 'templates', 'vault', 'sync', 'duplicates', 'timeline', 'tasks', 'dashboard', 'habits', 'graph', 'map', 'stats', 'shared_lists', 'meeting_notes', 'import'] as const
export const CAPTURE_ACTIONS = ['photo', 'video', 'scan', 'ocr', 'voice', 'sketch', 'clipboard'] as const
export const EXPORT_ACTIONS = ['json_backup', 'markdown_zip', 'import_keep'] as const
export const LOCK_SCREEN_ACTIONS = ['list', 'pin', 'unpin'] as const
export const CLEANUP_ACTIONS = ['sort_lines', 'deduplicate_lines', 'clean_blank_lines', 'to_bullets', 'to_numbered', 'to_tasks', 'calculate'] as const
export const CHECKLIST_ACTIONS = ['uncheck_all', 'check_all', 'delete_checked', 'checked_to_bottom', 'sort_az'] as const
export const NOTE_ACTIONS = ['duplicate', 'lock'] as const
export const TAG_ACTIONS = ['create', 'rename', 'move', 'merge', 'delete'] as const
export const TRASH_ACTIONS = ['delete_forever', 'empty_trash'] as const
export const HISTORY_ACTIONS = ['list', 'restore'] as const
export const TEMPLATE_ACTIONS = ['list', 'use', 'save'] as const
export const HABIT_ACTIONS = ['list', 'add', 'tick', 'untick'] as const
export const WHEN_DONE_ACTIONS = ['mark_done', 'keep', 'archive', 'self_destruct'] as const
export const SEARCH_ACTIONS = ['list', 'save', 'delete'] as const
export const COVERS = ['none', 'image', ...Object.keys(COVER_GRADIENTS)]
export const SETTINGS_ACTIONS = ['list', 'change'] as const
/** Settings the assistant may change, with their allowed values; the same on Android. */
export const SETTINGS: Record<string, string[]> = {
  theme: ['system', 'light', 'dark'],
  layout: ['grid', 'list'],
  move_checked_to_bottom: ['on', 'off'],
  hide_previews: ['on', 'off'],
  spell_check: ['on', 'off'],
  auto_capitalize: ['on', 'off'],
  weekly_backup: ['on', 'off'],
  auto_archive_months: ['0', '3', '6', '12'],
}
export const PLACE_ACTIONS = ['set', 'remove'] as const
export const SHARED_ACTIONS = ['list', 'sync', 'stop'] as const
export const REPEAT_ACTIONS = ['daily', 'weekly', 'monthly', 'off', 'reset_now'] as const
const WEEKDAYS = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday']
const STR = { type: 'string' } as const
const STRS = (description: string) => ({ type: 'array' as const, items: { type: 'string' as const }, description })
const IDS = STRS('Note ids from search_notes or get_note results')

export const TOOLS: ToolSpec[] = [
  {
    name: 'search_notes',
    description: 'Find notes by words in their title, text, list items, tags or attachments, and/or by filters. With no query, lists notes matching the filters, newest first. Returns ids and short snippets.',
    parameters: {
      type: 'object',
      properties: {
        query: { type: 'string', description: 'Words to look for. Put related words and synonyms in ONE search, separated by OR, e.g. "doctor OR dr OR physician OR clinic OR dentist". Try another language if nothing is found.' },
        tag: { type: 'string', description: 'Only notes with this tag (or its sub-tags)' },
        untagged: { type: 'boolean', description: 'Only notes without any tag (true) or with at least one (false)' },
        where: { type: 'string', enum: ['notes', 'archive', 'trash', 'all'], description: 'notes = main list (default), archive, trash, or all but trash' },
        has_reminder: { type: 'boolean', description: 'Only notes with (true) or without (false) a time reminder' },
        type: { type: 'string', enum: ['text', 'checklist'] },
        color: { type: 'string', enum: colorKeys, description: 'Only notes with this colour' },
        has_phone: { type: 'boolean', description: 'Only notes that contain a phone number (true). Each result then lists its phone numbers.' },
        journal: { type: 'boolean', description: 'Only daily journal entries (true) or only other notes (false)' },
        days: { type: 'integer', description: 'Only notes created or edited in the last this many days' },
        full_text: { type: 'boolean', description: 'Return each note\'s full text (up to 2000 characters) instead of a snippet, so you need no get_note calls. Use it to read several notes at once, e.g. to reflect on recent journal entries.' },
        limit: { type: 'integer', description: 'Most results to return, default 10, at most 50' },
      },
    },
  },
  {
    name: 'get_note',
    description: 'Read one note in full: title, text, checklist items, tags, color, reminder, dates and attachment text.',
    parameters: { type: 'object', properties: { id: { ...STR, description: 'The note id' } }, required: ['id'] },
  },
  {
    name: 'list_tags',
    description: 'List every tag (nested tags as Parent/Child) with how many notes have it.',
    parameters: { type: 'object', properties: {} },
  },
  {
    name: 'create_note',
    description: 'Create a note. Give items to make a checklist instead of a text note.',
    parameters: {
      type: 'object',
      properties: {
        title: STR,
        body: { type: 'string', description: 'The note text (Markdown is fine). Leave out for a checklist.' },
        items: STRS('Checklist items; makes the note a checklist'),
        tags: STRS('Tag names; use Parent/Child for nested tags. New tags are created.'),
        color: { type: 'string', enum: colorKeys },
        pinned: { type: 'boolean' },
        reminder: { type: 'string', description: 'Reminder time in the user\'s local time, YYYY-MM-DDTHH:MM' },
      },
    },
  },
  {
    name: 'update_note',
    description: 'Change a note. Only the fields you give change. Use append_text or add_items to add without rewriting.',
    parameters: {
      type: 'object',
      properties: {
        id: STR,
        title: STR,
        body: { type: 'string', description: 'Replaces the whole text' },
        append_text: { type: 'string', description: 'Added as a new paragraph at the end of the text' },
        items: STRS('Replaces the whole checklist (makes it a checklist)'),
        add_items: STRS('Added to the end of the checklist (makes it a checklist)'),
        check_items: STRS('Tick the items whose text contains these words'),
        uncheck_items: STRS('Untick the items whose text contains these words'),
        color: { type: 'string', enum: colorKeys },
      },
      required: ['id'],
    },
  },
  {
    name: 'tag_notes',
    description: 'Add and/or remove tags on notes. New tags are created.',
    parameters: { type: 'object', properties: { ids: IDS, add: STRS('Tags to add, as Parent/Child paths'), remove: STRS('Tags to remove'), clear: { type: 'boolean', description: 'Remove every tag first' } }, required: ['ids'] },
  },
  {
    name: 'set_reminder',
    description: 'Set a time reminder on notes, or clear it when at is left out.',
    parameters: { type: 'object', properties: { ids: IDS, at: { type: 'string', description: 'Local time, YYYY-MM-DDTHH:MM' } }, required: ['ids'] },
  },
  {
    name: 'organize_notes',
    description: 'Pin, unpin, archive, unarchive, move to trash, or restore from trash.',
    parameters: {
      type: 'object',
      properties: { ids: IDS, action: { type: 'string', enum: ['pin', 'unpin', 'archive', 'unarchive', 'trash', 'restore'] } },
      required: ['ids', 'action'],
    },
  },
  {
    name: 'merge_notes',
    description: 'Merge notes into one new note, oldest first, keeping all text, checklist items (ticks kept, repeats once), images and other attachments, and tags. The originals go to the trash (their history stays) unless keep_originals. The user approves it first.',
    parameters: {
      type: 'object',
      properties: {
        ids: { ...IDS, description: 'Two or more note ids to merge' },
        title: { type: 'string', description: 'Title of the merged note; defaults to the first note\'s title' },
        keep_originals: { type: 'boolean', description: 'Keep the original notes instead of moving them to the trash' },
      },
      required: ['ids'],
    },
  },
  {
    name: 'organize_overview',
    description: 'Scans every note in ONE call and returns duplicate_groups (exact and near-duplicate notes with similarity % and snippets), related_groups (notes that share an identifier, title word or small tag, with snippets), untagged notes, and the tag tree (empty, similar or very big tags). Always call this FIRST when asked to find duplicates, merge duplicates, or reorganise notes/tags.',
    parameters: { type: 'object', properties: {} },
  },
  {
    name: 'summarize_notes',
    description: 'Write one new note that summarises or combines several notes in your own words (read them with get_note first). Tags and images of the originals come along. Then the app asks the user whether to keep the originals or move them to the trash; pass originals keep or trash only when the user already said which.',
    parameters: {
      type: 'object',
      properties: {
        ids: IDS, title: STR, text: { type: 'string', description: 'The summary you wrote (Markdown is fine)' },
        items: STRS('Optional checklist items, for a summary that is a list'),
        originals: { type: 'string', enum: ['ask', 'keep', 'trash'], description: 'Default ask' },
      },
      required: ['ids', 'title', 'text'],
    },
  },
  {
    name: 'split_note',
    description: 'Split one note into several new notes. Read it with get_note first. Each part gets its own title and text and/or checklist items (an item that matches one in the note keeps its tick), and attachments by their position in get_note\'s attachments list (attachments not given to any part go to the first part). New notes keep the tags and color. The original goes to the trash (its history stays) unless keep_original. The user approves it first.',
    parameters: {
      type: 'object',
      properties: {
        id: STR,
        parts: {
          type: 'array',
          description: 'Two or more new notes',
          items: {
            type: 'object',
            properties: {
              title: STR,
              body: { type: 'string', description: 'Text of this part' },
              items: STRS('Checklist items of this part; makes it a checklist'),
              attachments: { type: 'array', items: { type: 'integer' }, description: '0-based positions in the note\'s attachments list' },
            },
          },
        },
        keep_original: { type: 'boolean', description: 'Keep the original note instead of moving it to the trash' },
      },
      required: ['id', 'parts'],
    },
  },
  {
    name: 'move_items',
    description: 'Move checklist items, a passage of text and/or attachments from one note to another, keeping ticks and files. The user approves it first.',
    parameters: {
      type: 'object',
      properties: {
        from: { ...STR, description: 'Id of the note to take them from' },
        to: { ...STR, description: 'Id of the note to put them in' },
        items: STRS('Move the checklist items whose text contains these words'),
        text: { type: 'string', description: 'A passage copied exactly from the source note\'s text; it is cut there and added at the end of the other note' },
        attachments: { type: 'array', items: { type: 'integer' }, description: '0-based positions in the source note\'s attachments list' },
      },
      required: ['from', 'to'],
    },
  },
  {
    name: 'plan_steps',
    description: 'Before a request with several steps or bulk changes, or one you can only partly do with your tools, show the user your plan: each step marked doable or not. The user picks Run the doable steps or Cancel. Steps you can\'t do go on the app\'s AI wish list. Give a workaround where there is a close alternative you can do (it then counts as a doable step).',
    parameters: {
      type: 'object',
      properties: {
        steps: {
          type: 'array',
          items: {
            type: 'object',
            properties: {
              step: { type: 'string', description: 'What the step does, in a few plain words' },
              doable: { type: 'boolean', description: 'true if your tools can do it' },
              why_not: { type: 'string', description: 'For a step you can\'t do: one plain line on what the app can\'t do' },
              workaround: { type: 'string', description: 'For a step you can\'t do: a close alternative you can do instead' },
            },
            required: ['step', 'doable'],
          },
        },
      },
      required: ['steps'],
    },
  },
  {
    name: 'checklist_tools',
    description: 'Tidy a checklist: untick or tick every item, delete the ticked items, move ticked items to the bottom, or sort A to Z.',
    parameters: { type: 'object', properties: { id: STR, action: { type: 'string', enum: [...CHECKLIST_ACTIONS] } }, required: ['id', 'action'] },
  },
  {
    name: 'note_tools',
    description: 'duplicate: make a copy of each note (with its images). lock: move notes into the Private Vault (needs the vault unlocked). Unlocking is only done by the user.',
    parameters: { type: 'object', properties: { ids: IDS, action: { type: 'string', enum: [...NOTE_ACTIONS] } }, required: ['ids', 'action'] },
  },
  {
    name: 'tag_tools',
    description: 'Tags can nest (Parent/Child/Grandchild). create: a tag path (tag), with any missing parents. rename a tag (name). move it under another tag (parent; empty for the top level), with its sub-tags. merge it into another tag (into, made if missing): its notes get that tag and its sub-tags move under it. delete it (notes keep their other tags, sub-tags move up; asks the user first). All can be undone.',
    parameters: {
      type: 'object',
      properties: { action: { type: 'string', enum: [...TAG_ACTIONS] }, tag: { type: 'string', description: 'The tag, as Parent/Child or just its name' }, name: { type: 'string', description: 'New name for rename' }, parent: { type: 'string', description: 'For move: the new parent tag, or empty for the top level' }, into: { type: 'string', description: 'For merge: the tag to merge into' } },
      required: ['action', 'tag'],
    },
  },
  {
    name: 'trash_tools',
    description: 'delete_forever: delete notes that are in the trash for good. empty_trash: delete everything in the trash for good. Both ask the user first and can\'t be undone. Locked notes are left alone.',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...TRASH_ACTIONS] }, ids: IDS }, required: ['action'] },
  },
  {
    name: 'note_history',
    description: 'list: a note\'s saved versions (newest first, numbered from 1). restore: put the note back to one of them (version number from list).',
    parameters: { type: 'object', properties: { id: STR, action: { type: 'string', enum: [...HISTORY_ACTIONS] }, version: { type: 'integer', description: 'For restore: the number from list' } }, required: ['id', 'action'] },
  },
  {
    name: 'template_tools',
    description: 'list: the note templates. use: make a new note from a template (name). save: save a note (id) as a new template (name).',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...TEMPLATE_ACTIONS] }, name: { type: 'string', description: 'Template name' }, id: { type: 'string', description: 'For save: the note id' } }, required: ['action'] },
  },
  {
    name: 'repeat_tools',
    description: 'A repeating checklist unticks itself on a schedule. daily, weekly (day: a weekday name) or monthly (day: 1-31) sets it; off stops it; reset_now unticks everything now.',
    parameters: { type: 'object', properties: { id: STR, action: { type: 'string', enum: [...REPEAT_ACTIONS] }, day: { type: 'string', description: 'Weekday name for weekly, or day of the month for monthly' } }, required: ['id', 'action'] },
  },
  {
    name: 'replace_text',
    description: 'Find and replace words across notes (titles, text and list items). Asks the user first when more than one note changes.',
    parameters: {
      type: 'object',
      properties: { find: STR, replace: { type: 'string', description: 'The new words; empty removes them' }, ids: { ...IDS, description: 'Only these notes; all notes when left out' }, match_case: { type: 'boolean' } },
      required: ['find', 'replace'],
    },
  },
  {
    name: 'daily_note',
    description: 'Open today\'s daily note, making it (with yesterday\'s unticked items) when there is none yet.',
    parameters: { type: 'object', properties: {} },
  },
  {
    name: 'habit_tools',
    description: 'Habits are tracked day by day. list: habits with streaks and whether today is ticked. add: a new habit (name). tick / untick: mark a habit (id) done or not for a day (YYYY-MM-DD, default today).',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...HABIT_ACTIONS] }, id: STR, name: STR, day: { type: 'string', description: 'YYYY-MM-DD, default today' } }, required: ['action'] },
  },
  {
    name: 'pin_in_tag',
    description: 'Pin a note at the top of one tag\'s list (pinned true), or unpin it there (false). The note must have the tag.',
    parameters: { type: 'object', properties: { id: STR, tag: { type: 'string', description: 'The tag, as Parent/Child or just its name' }, pinned: { type: 'boolean' } }, required: ['id', 'tag', 'pinned'] },
  },
  {
    name: 'when_done',
    description: 'What happens when a note is done (its last item is ticked, its end date passes, or Mark done is used). archive: it moves to Archive. self_destruct: it moves to Trash 24 h later unless the user taps Keep. keep: nothing happens. Optional ends: a date after which it counts as done. mark_done: the note is done now.',
    parameters: { type: 'object', properties: { id: STR, action: { type: 'string', enum: [...WHEN_DONE_ACTIONS] }, ends: { type: 'string', description: 'Optional end date, YYYY-MM-DD or YYYY-MM-DDTHH:MM' } }, required: ['id', 'action'] },
  },
  {
    name: 'snooze_reminder',
    description: 'Snooze notes\' reminders: remind again in some minutes (default 60) or at a time (until).',
    parameters: { type: 'object', properties: { ids: IDS, minutes: { type: 'integer', description: 'Minutes from now, default 60' }, until: { type: 'string', description: 'Local time, YYYY-MM-DDTHH:MM' } }, required: ['ids'] },
  },
  {
    name: 'set_cover',
    description: 'Give a note a cover on its card: image (its first image), a gradient (sunrise, ocean, forest, dusk, slate, sand), or none to remove it.',
    parameters: { type: 'object', properties: { id: STR, cover: { type: 'string', enum: COVERS } }, required: ['id', 'cover'] },
  },
  {
    name: 'saved_searches',
    description: 'Saved searches appear first in the filter bar. list: every saved search. save: a new one (name, plus words in query and/or a tag and/or a color). delete: remove one by name. To run one, use search_notes with its query.',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...SEARCH_ACTIONS] }, name: STR, query: STR, tag: STR, color: { type: 'string', enum: colorKeys } }, required: ['action'] },
  },
  {
    name: 'app_settings',
    description: 'list: the app settings you can change and their values. change: set one (setting, value). theme: system, light or dark. layout: grid or list. move_checked_to_bottom, hide_previews (cards show titles only), spell_check, auto_capitalize, weekly_backup (to Google Drive): on or off. auto_archive_months: 0 (off), 3, 6 or 12. Security settings (vault, PIN, app lock, AI key) are only changed by the user.',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...SETTINGS_ACTIONS] }, setting: { type: 'string', enum: Object.keys(SETTINGS) }, value: STR }, required: ['action'] },
  },
  {
    name: 'sync_now',
    description: 'Sync notes with Google Drive now.',
    parameters: { type: 'object', properties: {} },
  },
  {
    name: 'place_reminder',
    description: 'A location reminder on a note. set: a place label (place) and/or a street address, and optional lat/lng and radius_m (default 150). With coordinates the phone alerts on arrival. remove: take the place off the note.',
    parameters: {
      type: 'object',
      properties: { id: STR, action: { type: 'string', enum: [...PLACE_ACTIONS] }, place: STR, address: STR, lat: { type: 'number' }, lng: { type: 'number' }, radius_m: { type: 'integer' } },
      required: ['id', 'action'],
    },
  },
  {
    name: 'shared_lists',
    description: 'Live shared checklists. list: lists shared on this device and with whom. sync: sync one (id) or all now. stop: stop sharing a list on every device (asks the user first; the note stays). Starting to share with someone is done by the user from the note, because Google emails them.',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...SHARED_ACTIONS] }, id: STR }, required: ['action'] },
  },
  {
    name: 'journal_entry',
    description: 'Open today\'s journal entry, making it with today\'s question when there is none yet.',
    parameters: { type: 'object', properties: {} },
  },
  {
    name: 'random_note',
    description: 'Open a random note from the main list, to rediscover something.',
    parameters: { type: 'object', properties: {} },
  },
  {
    name: 'open_screen',
    description: 'Show one of the app\'s screens, when the user asks to go to it. Includes meeting_notes (Calendar meeting notes) and import (Google Keep Takeout & backups).',
    parameters: { type: 'object', properties: { screen: { type: 'string', enum: [...SCREENS] } }, required: ['screen'] },
  },
  {
    name: 'filter_by_color',
    description: 'Open the Notes screen filtered to one note colour (or "all" to clear the colour filter).',
    parameters: { type: 'object', properties: { color: { type: 'string', enum: ['all', ...colorKeys], description: 'Note colour key, or "all" to show every colour' } }, required: ['color'] },
  },
  {
    name: 'open_capture',
    description: 'Open a capture screen so the user can take a photo, record a video, scan a document, read text from a photo (ocr), record a voice note, draw a sketch, or save what is on their clipboard.',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...CAPTURE_ACTIONS] } }, required: ['action'] },
  },
  {
    name: 'export_notes',
    description: 'Export or import notes. import_keep: open Google Keep Takeout import. json_backup: save a JSON backup of all notes (locked notes stay encrypted; asks the user first). markdown_zip: save plain Markdown files and attachments as a .zip (locked notes are left out; asks the user first).',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...EXPORT_ACTIONS] } }, required: ['action'] },
  },
  {
    name: 'lock_screen',
    description: 'Notes pinned to the Android lock screen (phone only). list: notes currently pinned to the lock screen. pin: show a note on the lock screen (asks the user first; private and locked notes are never allowed). unpin: take a note off the lock screen.',
    parameters: { type: 'object', properties: { action: { type: 'string', enum: [...LOCK_SCREEN_ACTIONS] }, id: { ...STR, description: 'The note id (for pin and unpin)' } }, required: ['action'] },
  },
  {
    name: 'text_cleanup',
    description: 'Tidy or calculate text inside a note. sort_lines: sort lines A-Z. deduplicate_lines: remove duplicate lines. clean_blank_lines: trim trailing spaces and extra blank lines. to_bullets / to_numbered / to_tasks: convert lines to a bullet list, numbered list or Markdown tasks. calculate: evaluate math, percentages and unit conversions in the note.',
    parameters: { type: 'object', properties: { id: { ...STR, description: 'The note id' }, action: { type: 'string', enum: [...CLEANUP_ACTIONS] } }, required: ['id', 'action'] },
  },
  {
    name: 'show_notes',
    description: 'Show notes to the user as tappable cards under your reply. Use it whenever the user asks to find, list or see notes.',
    parameters: { type: 'object', properties: { ids: IDS }, required: ['ids'] },
  },
  {
    name: 'open_note',
    description: 'Open a note on screen for the user, when they ask to open or go to it.',
    parameters: { type: 'object', properties: { id: STR }, required: ['id'] },
  },
]

// ---------------- Helpers ----------------
const pad = (n: number) => String(n).padStart(2, '0')
/** Local time as YYYY-MM-DDTHH:MM. */
export function localIso(ms: number): string {
  const d = new Date(ms)
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}
/** Reads YYYY-MM-DD[THH:MM[:SS]] as local time (a date alone means 09:00); an explicit offset is honoured. */
export function parseLocalTime(text: string): number | null {
  const s = text.trim()
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{1,2}):(\d{2})(?::(\d{2}))?)?$/.exec(s)
  if (m) {
    const d = new Date(+m[1], +m[2] - 1, +m[3], m[4] ? +m[4] : 9, m[5] ? +m[5] : 0, m[6] ? +m[6] : 0)
    return Number.isNaN(d.getTime()) ? null : d.getTime()
  }
  const t = Date.parse(s)
  return Number.isNaN(t) ? null : t
}

function title(n: Note): string {
  return n.title.trim() || n.body.trim().split('\n')[0].slice(0, 60) || sortedChecklist(n)[0]?.text.slice(0, 60) || 'Untitled'
}
function strs(v: unknown): string[] {
  if (Array.isArray(v)) return v.map((x) => String(x ?? '').trim()).filter(Boolean)
  if (typeof v === 'string' && v.trim()) return [v.trim()]
  return []
}
function str(v: unknown): string | undefined { return typeof v === 'string' ? v : v == null ? undefined : String(v) }

function snippet(n: Note, words: string[]): string {
  const text = fullText(n).replace(/\s+/g, ' ').trim()
  if (!words.length) return text.slice(0, 160)
  const lower = text.toLowerCase()
  let at = -1
  for (const w of words) { const i = lower.indexOf(w); if (i >= 0 && (at < 0 || i < at)) at = i }
  const start = Math.max(0, at - 50)
  return (start > 0 ? '…' : '') + text.slice(start, start + 160)
}

function summary(n: Note, port: NotesPort, words: string[] = []) {
  return {
    id: n.id, title: title(n), snippet: snippet(n, words),
    type: n.noteType === 'CHECKLIST' ? 'checklist' : 'text',
    tags: n.tagIds.map((t) => port.tagPath(t).replace(/ › /g, '/')).filter(Boolean),
    pinned: n.isPinned, archived: n.isArchived, trashed: n.isTrashed,
    reminder: n.reminderTimeMillis ? localIso(n.reminderTimeMillis) : null,
    updated: localIso(n.updatedAt).slice(0, 10),
  }
}

/** Resolves a colour key, Keep alias (RED, PINK, BROWN, CERULEAN, GREY), or display name ("Buttercream"). */
export function resolveColorKey(raw: string | undefined | null): string | null {
  const k = raw?.trim().toUpperCase() ?? ''
  if (!k) return null
  if (k === 'DEFAULT' || k === 'PAPER' || k === 'NONE') return 'DEFAULT'
  if (k === 'RED' || k === 'CORAL' || k === 'PINK' || k === 'BLUSH CLAY') return 'CORAL'
  if (k === 'ORANGE' || k === 'BROWN' || k === 'SOFT APRICOT') return 'ORANGE'
  if (k === 'YELLOW' || k === 'BUTTERCREAM') return 'YELLOW'
  if (k === 'GREEN' || k === 'SAGE MIST') return 'GREEN'
  if (k === 'TEAL' || k === 'CERULEAN' || k === 'DEWDROP') return 'TEAL'
  if (k === 'BLUE' || k === 'PERIWINKLE') return 'BLUE'
  if (k === 'PURPLE' || k === 'LAVENDER') return 'PURPLE'
  if (k === 'GRAY' || k === 'GREY' || k === 'WARM SAND') return 'GRAY'
  return NOTE_COLORS.find((c) => c.key === k || c.name.toUpperCase() === k)?.key ?? null
}

/** Searches the readable notes; private notes are only counted. */
export function searchNotes(port: NotesPort, args: Record<string, unknown>, now = Date.now()) {
  const where = str(args.where) ?? 'notes'
  const limit = Math.max(1, Math.min(50, Number(args.limit) || 10))
  const all = port.notes()
  const inScope = (n: Note) => where === 'trash' ? n.isTrashed : where === 'archive' ? n.isArchived && !n.isTrashed : where === 'all' ? !n.isTrashed : !n.isArchived && !n.isTrashed
  const scoped = all.filter(inScope)
  const locked = scoped.filter((n) => hidden(port, n)).length
  let list = scoped.filter((n) => !hidden(port, n))
  const tagName = str(args.tag)?.trim().toLowerCase()
  if (tagName) {
    const tags = port.tags()
    const wanted = tags.filter((t) => t.name.toLowerCase() === tagName.split(/[/›]/).pop()!.trim() || port.tagPath(t.id).toLowerCase().replace(/ › /g, '/') === tagName)
    const ids = new Set<string>()
    const add = (id: string) => { if (ids.has(id)) return; ids.add(id); tags.filter((c) => c.parentId === id).forEach((c) => add(c.id)) }
    wanted.forEach((t) => add(t.id))
    list = list.filter((n) => n.tagIds.some((t) => ids.has(t)))
  }
  if (typeof args.untagged === 'boolean') list = list.filter((n) => (n.tagIds.length === 0) === args.untagged)
  if (typeof args.has_reminder === 'boolean') list = list.filter((n) => (n.reminderTimeMillis != null) === args.has_reminder)
  if (args.type === 'checklist') list = list.filter((n) => n.noteType === 'CHECKLIST')
  if (args.type === 'text') list = list.filter((n) => n.noteType !== 'CHECKLIST')
  const rawColor = str(args.color)?.trim()
  if (rawColor) {
    const key = resolveColorKey(rawColor)
    if (!key) return { count: 0, notes: [] as ReturnType<typeof summary>[], locked_notes_not_searched: undefined as number | undefined, hint: undefined as string | undefined, error: `Unknown colour “${rawColor}”. Choose from ${colorKeys.join(', ')}.` }
    list = list.filter((n) => noteColor(n.colorKey).key === key)
  }
  if (typeof args.has_phone === 'boolean') list = list.filter((n) => (phoneNumbers(fullText(n)).length > 0) === args.has_phone)
  if (typeof args.journal === 'boolean') list = list.filter((n) => isJournal(n) === args.journal)
  const days = Number(args.days)
  if (days > 0) { const from = now - days * 86_400_000; list = list.filter((n) => Math.max(n.createdAt, n.updatedAt) >= from) }

  const query = str(args.query)?.trim() ?? ''
  // "doctor OR dr OR clinic" (or "doctor | dr") finds notes with any of them, in one search.
  const alternatives = query.split(/\s+OR\s+|\s*\|\s*/).map((q) => q.trim()).filter(Boolean)
  const words = [...new Set(alternatives.flatMap((q) => tokenize(q)))]
  let scored: { n: Note; score: number }[]
  if (!query) {
    scored = list.map((n) => ({ n, score: 0 }))
    scored.sort((a, b) => Number(b.n.isPinned) - Number(a.n.isPinned) || b.n.updatedAt - a.n.updatedAt)
  } else {
    scored = list.map((n) => {
      const body = fullText(n).toLowerCase()
      const titleWords = new Set(tokenize(n.title))
      const bodyWords = new Set(tokenize(body))
      const tagWords = new Set(n.tagIds.flatMap((t) => tokenize(port.tagPath(t))))
      let score = 0
      for (const alt of alternatives) if (alt.length >= 4 && body.includes(alt.toLowerCase())) score += 4
      for (const w of words) {
        if (titleWords.has(w)) score += 3
        if (tagWords.has(w)) score += 2
        if (bodyWords.has(w)) score += 1
        else if (w.length >= 4 && body.includes(w)) score += 0.5
      }
      return { n, score }
    }).filter((x) => x.score > 0)
    scored.sort((a, b) => b.score - a.score || b.n.updatedAt - a.n.updatedAt)
  }
  const withPhones = (n: Note, o: Record<string, unknown>) => {
    if (args.has_phone !== true) return o
    return { ...o, phones: phoneNumbers(fullText(n)).slice(0, 10) }
  }
  return {
    count: scored.length,
    notes: scored.slice(0, limit).map((x) => withPhones(x.n, args.full_text === true
      ? { ...summary(x.n, port), snippet: undefined, text: clip(fullText(x.n), 2000) }
      : summary(x.n, port, words.length ? words : phrase(query)))),
    ...(locked ? { locked_notes_not_searched: locked } : {}),
    ...(!scored.length && query ? { hint: 'Nothing matched these words. Search once more with related words joined by OR, or with filters only (for example has_phone: true) and full_text: true to look through the notes yourself.' } : {}),
  }
}

/** Phone numbers in a text: 7 to 15 digits, with spaces, dots, dashes, brackets or a leading +. */
export function phoneNumbers(text: string): string[] {
  const out: string[] = []
  for (const m of text.matchAll(/(?<![\w])\+?\(?\d[\d\s().-]{5,}\d(?![\w])/g)) {
    const raw = m[0].trim()
    const digits = raw.replace(/\D/g, '')
    if (digits.length < 7 || digits.length > 15) continue
    // Dates and times like 2026-12-20 or 10.30.2025 aren't phone numbers.
    if (/^\d{4}-\d{2}-\d{2}$|^\d{1,2}[./-]\d{1,2}[./-]\d{2,4}$/.test(raw)) continue
    if (!out.includes(raw)) out.push(raw)
  }
  return out
}
/** A private note the AI can't use now. */
export const hidden = (port: NotesPort, n: Note) => isPrivate(n) && !port.canUsePrivate?.(n)
const clip = (t: string, max: number) => (t.length > max ? `${t.slice(0, max)}…(cut)` : t)
const phrase = (q: string) => (q ? [q.toLowerCase()] : [])

function readable(port: NotesPort, id: unknown): Note | string {
  const n = port.notes().find((x) => x.id === String(id ?? ''))
  if (!n) return 'No note has that id. Search for it first.'
  if (hidden(port, n)) return 'That note is locked and private; it can\'t be read or changed here.'
  return n
}

function detail(n: Note, port: NotesPort) {
  const body = n.body.length > 8000 ? n.body.slice(0, 8000) + '\n…(cut)' : n.body
  return {
    ...summary(n, port), snippet: undefined, body,
    items: n.noteType === 'CHECKLIST' ? sortedChecklist(n).map((c) => ({ text: c.text, done: c.isChecked })) : undefined,
    color: noteColor(n.colorKey).key,
    created: localIso(n.createdAt).slice(0, 10),
    attachments: n.attachments.length ? n.attachments.map((a) => ({ type: a.type.toLowerCase(), text: [a.caption, a.transcript].filter((x) => x?.trim()).join(' — ') || undefined })) : undefined,
    location: n.locationName ?? undefined,
  }
}

async function tagIds(port: NotesPort, names: string[]): Promise<string[]> {
  const out: string[] = []
  for (const name of names) { const t = await port.ensureTag(name); if (t && !out.includes(t.id)) out.push(t.id) }
  return out
}
function findTagIds(port: NotesPort, names: string[]): string[] {
  const lower = names.map((n) => n.toLowerCase().replace(/ › /g, '/'))
  return port.tags().filter((t) => lower.includes(t.name.toLowerCase()) || lower.includes(port.tagPath(t.id).toLowerCase().replace(/ › /g, '/'))).map((t) => t.id)
}

/** Keeps a note's state so Undo can put it back (and a "Before AI" version of its content). */
export const rememberBefore = (fx: TurnEffects, n: Note, port: NotesPort) => remember(fx, n, port, true)
async function remember(fx: TurnEffects, n: Note, port: NotesPort, content = false) {
  if (fx.before.some((b) => b.id === n.id) || fx.created.includes(n.id)) return
  fx.before.push(structuredClone(n))
  if (content) await port.snapshot(n, 'Before AI')
}
function addSource(fx: TurnEffects, id: string) { if (!fx.sources.includes(id)) fx.sources.push(id) }
const quote = (n: Note) => `“${title(n)}”`

const DECLINED = { declined: true, message: 'The user said no, so nothing changed. Don\'t try again or another way unless they ask.' }
const askWith = (confirm: Confirm | undefined, fx: TurnEffects, a: Approval) => (confirm && !fx.planApproved ? confirm(a) : Promise.resolve(true))
const byCreated = (x: { createdAt: number }, y: { createdAt: number }) => x.createdAt - y.createdAt
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const short = (t: string, max = 80) => { const s = t.replace(/\s+/g, ' ').trim(); return s.length > max ? s.slice(0, max - 1) + '…' : s }
const normal = (t: string) => t.toLowerCase().replace(/\s+/g, ' ').trim()

/** Checklist items for [texts]; one that matches an item of [source] keeps its tick and indent. */
function itemsFrom(texts: string[], source: ChecklistItem[]): ChecklistItem[] {
  const unused = [...source]
  return texts.map((text, i) => {
    const at = unused.findIndex((c) => normal(c.text) === normal(text))
    const match = at >= 0 ? unused.splice(at, 1)[0] : undefined
    return newChecklistItem(text, { sortOrder: i, isChecked: match?.isChecked ?? false, indentLevel: match?.indentLevel ?? 0 })
  })
}
/** Valid, distinct 0-based attachment positions. */
function positions(v: unknown, count: number, taken = new Set<number>()): number[] {
  const out: number[] = []
  for (const x of Array.isArray(v) ? v : []) {
    const i = Number(x)
    if (Number.isInteger(i) && i >= 0 && i < count && !taken.has(i)) { taken.add(i); out.push(i) }
  }
  return out
}
/** Runs [make] and records the tags it created, so Undo can remove them again. */
async function trackTags<T>(fx: TurnEffects, port: NotesPort, make: () => Promise<T>): Promise<T> {
  const before = new Set(port.tags().map((t) => t.id))
  const out = await make()
  const made = port.tags().filter((t) => !before.has(t.id)).map((t) => t.id)
  if (made.length) (fx.tagsCreated ??= []).push(...made)
  return out
}
/** Deletes a tag, remembering its notes and its path so Undo can bring it back. */
async function deleteTagUndoably(fx: TurnEffects, port: NotesPort, tag: Tag): Promise<number> {
  let locked = 0
  for (const n of port.notes().filter((x) => x.tagIds.includes(tag.id))) {
    if (hidden(port, n)) { locked++; continue }
    await remember(fx, n, port)
  }
  for (const c of port.tags().filter((t) => t.parentId === tag.id)) rememberTag(fx, c)
  ;(fx.tagsDeleted ??= []).push({ tag: { ...tag }, path: port.tagPath(tag.id).replace(/ › /g, '/') })
  await port.deleteTag(tag.id)
  return locked
}
const SIMILAR = (x: string) => x.toLowerCase().normalize('NFKD').replace(/[^\p{L}\p{N}]/gu, '').replace(/(es|s)$/, '')
function editDistance(x: string, y: string): number {
  const d = Array.from({ length: x.length + 1 }, (_, i) => [i, ...Array(y.length).fill(0)])
  for (let j = 1; j <= y.length; j++) d[0][j] = j
  for (let i = 1; i <= x.length; i++) for (let j = 1; j <= y.length; j++) d[i][j] = Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + (x[i - 1] === y[j - 1] ? 0 : 1))
  return d[x.length][y.length]
}
/** What a reorganisation could start from; the same shape on Android. */
export function organizeOverview(port: NotesPort) {
  const notes = port.notes().filter((n) => !n.isTrashed && !hidden(port, n) && n.sourceFingerprint !== HABIT_FINGERPRINT)
  const tags = port.tags()
  const path = (id: string) => port.tagPath(id).replace(/ › /g, '/')
  const below = (id: string): Set<string> => { const out = new Set([id]); let grew = true; while (grew) { grew = false; for (const t of tags) if (t.parentId && out.has(t.parentId) && !out.has(t.id)) { out.add(t.id); grew = true } } return out }
  const tree = tags.map((t) => { const sub = below(t.id); return { tag: path(t.id), notes: notes.filter((n) => n.tagIds.includes(t.id)).length, with_subtags: notes.filter((n) => n.tagIds.some((x) => sub.has(x))).length, subtags: sub.size - 1 } }).sort((x, y) => x.tag.localeCompare(y.tag))
  const similar: string[][] = []
  for (let i = 0; i < tags.length; i++) for (let j = i + 1; j < tags.length; j++) {
    const x = SIMILAR(tags[i].name), y = SIMILAR(tags[j].name)
    if (x && (x === y || (Math.min(x.length, y.length) >= 5 && editDistance(x, y) <= 1))) similar.push([path(tags[i].id), path(tags[j].id)])
  }
  const active = notes.filter((n) => !n.isArchived)
  const untagged = active.filter((n) => n.tagIds.length === 0)
  const dupes = findDuplicates(active, 0.65).slice(0, 15)
  const groups = suggest(active, tags).slice(0, 10)
  const noteSnippet = (n: Note) => short(n.body || n.checklist.map((c) => c.text).join(', '), 100)
  return {
    notes: notes.length,
    tags: tree,
    empty_tags: tree.filter((t) => t.with_subtags === 0).map((t) => t.tag),
    similar_tags: similar.slice(0, 20),
    big_tags: tree.filter((t) => t.notes > 40).map((t) => t.tag),
    untagged: { count: untagged.length, notes: untagged.slice(0, 40).map((n) => ({ id: n.id, title: title(n), snippet: short(n.body || n.checklist.map((c) => c.text).join(', '), 70) })) },
    duplicate_groups: dupes.map((g) => {
      const all = [g.primary, ...g.duplicates]
      return { similarity_pct: Math.round(g.similarity * 100), ids: all.map((n) => n.id), titles: all.map(title), snippets: all.map(noteSnippet) }
    }),
    related_groups: groups.map((g) => ({ why: g.reason, ids: g.notes.map((n) => n.id), titles: g.notes.map(title), snippets: g.notes.map(noteSnippet) })),
  }
}

function rememberTag(fx: TurnEffects, tag: Tag) {
  fx.tagsBefore ??= []
  if (!fx.tagsBefore.some((t) => t.id === tag.id)) fx.tagsBefore.push({ ...tag })
}
function checklistText(json: string): string {
  try { return (JSON.parse(json) as { text: string }[]).map((c) => c.text).join(', ') } catch { return '' }
}

async function trashOriginal(fx: TurnEffects, n: Note, port: NotesPort, label: string) {
  await remember(fx, n, port, true)
  await port.save({ ...n, isTrashed: true, isPinned: false, trashedAt: Date.now() }, label)
}

/** Runs one tool call; the result goes back to the model. Errors come back as { error }. */
export async function runTool(call: ToolCall, port: NotesPort, fx: TurnEffects, confirm?: Confirm): Promise<unknown> {
  const a = call.args ?? {}
  try {
    switch (call.name) {
      case 'checklist_tools': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        if (n.noteType !== 'CHECKLIST') return { error: 'That note isn\'t a checklist.' }
        const action = String(a.action ?? '')
        let items = sortedChecklist(n).map((c) => ({ ...c }))
        const done = items.filter((c) => c.isChecked).length
        let what: string
        if (action === 'uncheck_all') { items.forEach((c) => { c.isChecked = false }); what = `Unticked ${plural(done, 'item')}` }
        else if (action === 'check_all') { const open = items.length - done; items.forEach((c) => { c.isChecked = true }); what = `Ticked ${plural(open, 'item')}` }
        else if (action === 'delete_checked') { items = items.filter((c) => !c.isChecked); what = `Deleted ${plural(done, 'ticked item')}` }
        else if (action === 'checked_to_bottom') { items = [...items.filter((c) => !c.isChecked), ...items.filter((c) => c.isChecked)]; what = 'Moved ticked items to the bottom' }
        else if (action === 'sort_az') { items.sort((x, y) => x.text.localeCompare(y.text, undefined, { sensitivity: 'base' })); what = 'Sorted A to Z' }
        else return { error: 'Unknown action' }
        await remember(fx, n, port, true)
        const next = { ...n, checklist: items.map((c, i) => ({ ...c, sortOrder: i })) }
        await port.save(next, 'Tidied by AI')
        addSource(fx, n.id)
        fx.actions.push(`${what} in ${quote(n)}`)
        return { updated: detail(next, port) }
      }
      case 'note_tools': {
        const action = String(a.action ?? '')
        if (!(NOTE_ACTIONS as readonly string[]).includes(action)) return { error: 'Unknown action' }
        const done: Note[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          if (action === 'duplicate') {
            if (n.sensitiveKey) continue
            const copy = await port.create({
              title: n.title ? `${n.title} (Copy)` : 'Copy', body: n.body, noteType: n.noteType, colorKey: n.colorKey, tagIds: [...n.tagIds], isLocked: n.isLocked,
              checklist: sortedChecklist(n).map((c, i) => newChecklistItem(c.text, { isChecked: c.isChecked, indentLevel: c.indentLevel, sortOrder: i })),
              attachments: await port.copyAttachments(n.attachments),
            }, `Copied from “${title(n)}” by AI`)
            fx.created.push(copy.id)
            addSource(fx, copy.id)
            done.push(copy)
          } else {
            if (n.isLocked) continue
            await remember(fx, n, port, true)
            await port.save({ ...n, isLocked: true, isPinned: false }, 'Locked by AI')
            done.push(n)
          }
        }
        if (!done.length) return { error: action === 'lock' ? 'None of those notes could be locked.' : 'None of those notes could be copied.' }
        fx.actions.push(action === 'duplicate' ? `Made ${done.length === 1 ? `a copy: ${quote(done[0])}` : `${done.length} copies`}` : `Locked ${done.length === 1 ? quote(done[0]) : `${done.length} notes`} in the vault`)
        return action === 'duplicate' ? { created: done.map((d) => summary(d, port)) } : { locked: done.length }
      }
      case 'tag_tools': {
        const action = String(a.action ?? '')
        const wanted = str(a.tag)?.trim() ?? ''
        if (action === 'create') {
          if (!wanted) return { error: 'Give the tag path, e.g. Work/Projects.' }
          const made = await trackTags(fx, port, () => port.ensureTag(wanted))
          if (!made) return { error: 'That tag couldn\'t be made.' }
          fx.actions.push(`Made the tag ${port.tagPath(made.id).replace(/ › /g, '/')}`)
          return { created: port.tagPath(made.id).replace(/ › /g, '/') }
        }
        const [tag] = findTagIds(port, [wanted]).map((id) => port.tags().find((t) => t.id === id)!)
        if (!tag) return { error: `No tag called ${wanted}. Use list_tags.` }
        const path = port.tagPath(tag.id).replace(/ › /g, '/')
        if (action === 'rename') {
          const name = str(a.name)?.trim()
          if (!name) return { error: 'Give the new name.' }
          rememberTag(fx, tag)
          await port.updateTag(tag.id, { name })
          fx.actions.push(`Renamed the tag ${path} to ${name}`)
          return { renamed: name }
        }
        if (action === 'move') {
          const parentName = str(a.parent)?.trim() ?? ''
          let parentId: string | null = null
          if (parentName) {
            const p = await trackTags(fx, port, () => port.ensureTag(parentName))
            if (!p) return { error: 'That parent tag couldn\'t be made.' }
            parentId = p.id
            let cur: Tag | undefined = p
            while (cur) { if (cur.id === tag.id) return { error: 'A tag can\'t go inside itself or its own sub-tag.' }; cur = port.tags().find((t) => t.id === cur!.parentId) }
          }
          rememberTag(fx, tag)
          await port.updateTag(tag.id, { parentId })
          fx.actions.push(parentName ? `Moved the tag ${path} under ${parentName}` : `Moved the tag ${path} to the top level`)
          return { moved: port.tagPath(tag.id).replace(/ › /g, '/') }
        }
        if (action === 'merge') {
          const intoName = str(a.into)?.trim() ?? ''
          if (!intoName) return { error: 'Give the tag to merge into.' }
          const [existing] = findTagIds(port, [intoName])
          const target = existing ? port.tags().find((t) => t.id === existing)! : await trackTags(fx, port, () => port.ensureTag(intoName))
          if (!target) return { error: 'That tag couldn\'t be made.' }
          let cur: Tag | undefined = target
          while (cur) { if (cur.id === tag.id) return { error: 'A tag can\'t merge into itself or its own sub-tag.' }; cur = port.tags().find((t) => t.id === cur!.parentId) }
          const into = port.tagPath(target.id).replace(/ › /g, '/')
          const notes = port.notes().filter((n) => n.tagIds.includes(tag.id) && !hidden(port, n))
          const subs = port.tags().filter((t) => t.parentId === tag.id)
          if (!(await askWith(confirm, fx, { title: `Merge the tag ${path} into ${into}?`, lines: [`${plural(notes.length, 'note')} get ${into} instead.`, ...(subs.length ? [`${plural(subs.length, 'sub-tag')} move under ${into}.`] : []), `${path} is then removed.`] }))) return DECLINED
          for (const n of notes) {
            await remember(fx, n, port)
            await port.save({ ...n, tagIds: [...new Set(n.tagIds.map((x) => (x === tag.id ? target.id : x)))] }, 'Tags merged by AI')
          }
          for (const c of subs) { rememberTag(fx, c); await port.updateTag(c.id, { parentId: target.id }) }
          const locked = await deleteTagUndoably(fx, port, port.tags().find((t) => t.id === tag.id) ?? tag)
          if (locked) (fx.permanent ??= []).push(`the tag ${path} on ${plural(locked, 'locked note')}`)
          fx.actions.push(`Merged the tag ${path} into ${into} (${plural(notes.length, 'note')})`)
          return { merged: path, into, notes: notes.length }
        }
        if (action === 'delete') {
          const count = port.notes().filter((n) => n.tagIds.includes(tag.id)).length
          if (!(await askWith(confirm, { ...fx, planApproved: false }, { title: `Delete the tag ${path}?`, lines: [`${plural(count, 'note')} keep their other tags; sub-tags move up a level.`] }))) return DECLINED
          const locked = await deleteTagUndoably(fx, port, tag)
          if (locked) (fx.permanent ??= []).push(`the tag ${path} on ${plural(locked, 'locked note')}`)
          fx.actions.push(`Deleted the tag ${path}`)
          return { deleted: path }
        }
        return { error: 'Unknown action' }
      }
      case 'trash_tools': {
        const action = String(a.action ?? '')
        const inTrash = port.notes().filter((n) => n.isTrashed)
        const pick = action === 'empty_trash' ? inTrash : action === 'delete_forever' ? inTrash.filter((n) => strs(a.ids).includes(n.id)) : null
        if (!pick) return { error: 'Unknown action' }
        const usable = pick.filter((n) => !hidden(port, n))
        const lockedLeft = pick.length - usable.length
        if (!usable.length) return { error: action === 'empty_trash' ? 'The trash has nothing I can delete.' : 'None of those notes are in the trash. Move them there first.' }
        if (!(await askWith(confirm, { ...fx, planApproved: false }, {
          title: `Delete ${plural(usable.length, 'note')} for good?`,
          lines: [...usable.slice(0, 6).map(quote), ...(usable.length > 6 ? [`…and ${usable.length - 6} more`] : []), ...(lockedLeft ? [`${plural(lockedLeft, 'locked note')} stay in the trash.`] : []), 'This can\'t be undone.'],
        }))) return DECLINED
        await port.deleteForever(usable.map((n) => n.id))
        const line = `Deleted ${plural(usable.length, 'note')} from the trash for good`
        ;(fx.permanent ??= []).push(line)
        fx.actions.push(line)
        return { deleted: usable.length, ...(lockedLeft ? { locked_left_in_trash: lockedLeft } : {}) }
      }
      case 'note_history': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        const list = await port.versions(n.id)
        if (a.action === 'list') {
          return { versions: list.slice(0, 20).map((v, i) => ({ version: i + 1, saved: localIso(v.savedAt), label: v.changeLabel, title: v.titleSnapshot, text: short(v.bodySnapshot || checklistText(v.checklistJsonSnapshot), 120) })) }
        }
        if (a.action !== 'restore') return { error: 'Unknown action' }
        const v = list[Number(a.version) - 1]
        if (!v) return { error: 'No version with that number. Use list first.' }
        let items: { text: string; isChecked: boolean; indentLevel?: number }[] = []
        try { items = JSON.parse(v.checklistJsonSnapshot) } catch { /* none */ }
        await remember(fx, n, port, true)
        const next: Note = { ...n, title: v.titleSnapshot, body: v.bodySnapshot, checklist: items.map((it, i) => newChecklistItem(it.text, { isChecked: it.isChecked, indentLevel: it.indentLevel ?? 0, sortOrder: i })) }
        await port.save(next, `Restored version from ${new Date(v.savedAt).toLocaleString()} by AI`)
        addSource(fx, n.id)
        fx.actions.push(`Put ${quote(n)} back to the version from ${new Date(v.savedAt).toLocaleString()}`)
        return { restored: detail(next, port) }
      }
      case 'template_tools': {
        const list = port.templates()
        const find = (name: string) => list.find((t) => t.name.toLowerCase() === name.toLowerCase()) ?? list.find((t) => t.name.toLowerCase().includes(name.toLowerCase()))
        if (a.action === 'list') return { templates: list.map((t) => ({ name: t.name, description: t.description || undefined, type: t.defaultNoteType === 'CHECKLIST' ? 'checklist' : 'text' })) }
        if (a.action === 'use') {
          const t = find(str(a.name)?.trim() ?? '')
          if (!t) return { error: 'No template has that name. Use list first.' }
          let items: { text: string; isChecked: boolean; indentLevel?: number }[] = []
          try { items = JSON.parse(t.defaultChecklistJson) } catch { /* none */ }
          const n = await port.create({
            title: t.defaultTitle, body: t.defaultBody, noteType: t.defaultNoteType, colorKey: t.defaultColorKey,
            checklist: items.map((it, i) => newChecklistItem(it.text, { isChecked: it.isChecked, indentLevel: it.indentLevel ?? 0, sortOrder: i })),
          }, `From template: ${t.name} (AI)`)
          fx.created.push(n.id)
          addSource(fx, n.id)
          fx.actions.push(`Made ${quote(n)} from the ${t.name} template`)
          return { created: summary(n, port) }
        }
        if (a.action === 'save') {
          const n = readable(port, a.id)
          if (typeof n === 'string') return { error: n }
          if (isPrivate(n)) return { error: 'A locked note can\'t become a template: templates aren\'t locked.' }
          const name = str(a.name)?.trim() || title(n)
          const t: NoteTemplate = {
            id: crypto.randomUUID(), name, description: 'Saved by the AI assistant', category: 'Custom', defaultTitle: n.title, defaultBody: n.body, defaultNoteType: n.noteType,
            defaultChecklistJson: JSON.stringify(sortedChecklist(n).map((c) => ({ text: c.text, isChecked: false, indentLevel: c.indentLevel }))), defaultColorKey: n.colorKey, isBuiltIn: false,
          }
          await port.saveTemplate(t)
          ;(fx.templatesCreated ??= []).push(t.id)
          fx.actions.push(`Saved ${quote(n)} as the template ${name}`)
          return { saved: name }
        }
        return { error: 'Unknown action' }
      }
      case 'repeat_tools': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        const action = String(a.action ?? '')
        const day = str(a.day)?.trim().toLowerCase() ?? ''
        let next: Note
        let what: string
        if (action === 'reset_now') {
          next = { ...n, checklist: n.checklist.map((c) => ({ ...c, isChecked: false })), body: uncheckMarkdownTasks(n.body) }
          what = `Unticked everything in ${quote(n)}`
        } else if (action === 'off') {
          next = { ...n, recurrenceRule: null, nextResetAt: null }
          what = `${quote(n)} no longer repeats`
        } else {
          let r: Recurrence
          if (action === 'daily') r = { kind: 'DAILY' }
          else if (action === 'weekly') {
            const i = WEEKDAYS.findIndex((w) => w.startsWith(day.slice(0, 3)) && day.length >= 3)
            if (i < 0) return { error: 'For weekly, give day as a weekday name.' }
            r = { kind: 'WEEKLY', dayOfWeek: i + 1 }
          } else if (action === 'monthly') {
            const d = parseInt(day, 10)
            if (!(d >= 1 && d <= 31)) return { error: 'For monthly, give day as 1 to 31.' }
            r = { kind: 'MONTHLY', dayOfMonth: d }
          } else return { error: 'Unknown action' }
          next = { ...n, recurrenceRule: encodeRecurrence(r), nextResetAt: nextResetAfter(r, Date.now()) }
          what = `${quote(n)} now unticks itself ${action === 'daily' ? 'every day' : action === 'weekly' ? `every ${WEEKDAYS[(r as { dayOfWeek: number }).dayOfWeek - 1].replace(/^./, (c) => c.toUpperCase())}` : `on day ${(r as { dayOfMonth: number }).dayOfMonth} of each month`}`
        }
        await remember(fx, n, port, true)
        await port.save(next, 'Repeat changed by AI')
        addSource(fx, n.id)
        fx.actions.push(what)
        return { done: true, repeats: next.recurrenceRule }
      }
      case 'replace_text': {
        const find = str(a.find) ?? ''
        if (!find.trim()) return { error: 'Give the words to find.' }
        const replacement = str(a.replace) ?? ''
        const flags = a.match_case === true ? 'g' : 'gi'
        const re = new RegExp(find.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), flags)
        const only = strs(a.ids)
        const targets = port.notes().filter((n) => !n.isTrashed && !hidden(port, n) && (!only.length || only.includes(n.id)))
        const changes: { n: Note; next: Note; count: number }[] = []
        for (const n of targets) {
          let count = 0
          const sub = (t: string) => t.replace(re, () => { count++; return replacement })
          const next = { ...n, title: sub(n.title), body: sub(n.body), checklist: n.checklist.map((c) => ({ ...c, text: sub(c.text) })) }
          if (count) changes.push({ n, next, count })
        }
        if (!changes.length) return { error: `No note contains “${find}”.` }
        const total = changes.reduce((x, c) => x + c.count, 0)
        if (changes.length > 1 && !(await askWith(confirm, fx, { title: `Replace “${find}” with “${replacement}” in ${plural(changes.length, 'note')}?`, lines: [...changes.slice(0, 6).map((c) => `${quote(c.n)} · ${c.count === 1 ? '1 match' : `${c.count} matches`}`), ...(changes.length > 6 ? [`…and ${changes.length - 6} more`] : [])] }))) return DECLINED
        for (const c of changes) {
          await remember(fx, c.n, port, true)
          await port.save(c.next, `Replaced “${find}” by AI`)
          addSource(fx, c.n.id)
        }
        fx.actions.push(`Replaced “${find}” with “${replacement}” ${total === 1 ? 'once' : `${total} times`} in ${changes.length === 1 ? quote(changes[0].n) : plural(changes.length, 'note')}`)
        return { notes: changes.length, matches: total }
      }
      case 'habit_tools': {
        const habits = port.notes().filter((n) => isHabit(n) && !hidden(port, n))
        if (a.action === 'list') {
          return { habits: habits.map((h) => { const st = habitStats(habitDays(h)); return { id: h.id, name: title(h), done_today: st.doneToday, streak: st.current, longest: st.longest, last_30_days: st.last30 } }) }
        }
        if (a.action === 'add') {
          const name = str(a.name)?.trim()
          if (!name) return { error: 'Give the habit a name.' }
          const n = await port.create({ title: name, body: '', sourceFingerprint: HABIT_FINGERPRINT, colorKey: 'GREEN' }, 'New habit (AI)')
          fx.created.push(n.id)
          fx.actions.push(`Added the habit ${quote(n)}`)
          return { added: { id: n.id, name } }
        }
        if (a.action === 'tick' || a.action === 'untick') {
          const h = habits.find((x) => x.id === str(a.id))
          if (!h) return { error: 'No habit has that id. Use list first.' }
          const day = str(a.day)?.trim() || dayKey(Date.now())
          if (!/^\d{4}-\d{2}-\d{2}$/.test(day)) return { error: 'day must be YYYY-MM-DD' }
          const has = habitDays(h).has(day)
          if (has === (a.action === 'tick')) return { unchanged: true }
          await remember(fx, h, port)
          await port.save({ ...h, body: toggleHabitDay(h.body, day) }, 'Habit by AI')
          fx.actions.push(`${a.action === 'tick' ? 'Ticked' : 'Unticked'} ${quote(h)} for ${day === dayKey(Date.now()) ? 'today' : day}`)
          return { done: true }
        }
        return { error: 'Unknown action' }
      }
      case 'pin_in_tag': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        const [tagId] = findTagIds(port, [str(a.tag)?.trim() ?? ''])
        if (!tagId) return { error: 'No tag has that name. Use list_tags.' }
        if (!n.tagIds.includes(tagId)) return { error: 'That note doesn\'t have that tag. Tag it first.' }
        const want = a.pinned !== false
        if ((n.pinnedInTags ?? []).includes(tagId) === want) return { unchanged: true }
        await port.togglePinInTag(n.id, tagId)
        ;(fx.pinToggles ??= []).push({ noteId: n.id, tagId })
        addSource(fx, n.id)
        fx.actions.push(`${want ? 'Pinned' : 'Unpinned'} ${quote(n)} ${want ? 'at the top of' : 'in'} ${port.tagPath(tagId).replace(/ › /g, '/')}`)
        return { pinned: want }
      }
      case 'when_done': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        const action = String(a.action ?? '')
        if (!(WHEN_DONE_ACTIONS as readonly string[]).includes(action)) return { error: 'Unknown action' }
        if (n.isTrashed) return { error: 'That note is in the trash.' }
        await remember(fx, n, port)
        addSource(fx, n.id)
        if (action === 'mark_done') {
          if (n.doneAt != null) return { unchanged: true, message: 'It is already done.' }
          await port.markDone(n.id)
          const after = port.notes().find((x) => x.id === n.id)
          fx.actions.push(`Marked ${quote(n)} done${after?.isArchived && !n.isArchived ? ' and archived it' : after?.destructAt ? '. It self-destructs in 24 h unless you tap Keep' : ''}`)
          return { done: true, archived: !!after?.isArchived, destructAt: after?.destructAt ? localIso(after.destructAt) : null }
        }
        const endsText = str(a.ends)?.trim()
        const ends = endsText ? parseLocalTime(endsText) : null
        if (endsText && ends == null) return { error: 'ends must be YYYY-MM-DD or YYYY-MM-DDTHH:MM' }
        const choice = action === 'archive' ? 'ARCHIVE' : action === 'self_destruct' ? 'SELF_DESTRUCT' : 'KEEP'
        await port.setWhenDone(n.id, choice, choice === 'KEEP' ? null : ends)
        fx.actions.push(
          choice === 'KEEP' ? `${quote(n)} stays put when done`
            : `${quote(n)} ${choice === 'ARCHIVE' ? 'archives' : 'self-destructs'} when done${ends ? ` (ends ${new Date(ends).toLocaleString()})` : ''}`,
        )
        return { whenDone: action, ends: ends ? localIso(ends) : null }
      }
      case 'snooze_reminder': {
        const untilText = str(a.until)?.trim()
        const until = untilText ? parseLocalTime(untilText) : null
        if (untilText && until == null) return { error: 'until must be YYYY-MM-DDTHH:MM' }
        const minutes = Math.max(1, Math.round(Number(a.minutes ?? 60)) || 60)
        const at = until ?? Date.now() + minutes * 60_000
        const done: Note[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string' || n.isTrashed) continue
          await remember(fx, n, port)
          await port.save({ ...n, reminderTimeMillis: at }, 'Reminder snoozed by AI')
          addSource(fx, n.id)
          done.push(n)
        }
        if (!done.length) return { error: 'None of those notes could be snoozed.' }
        fx.actions.push(`Snoozed ${done.length === 1 ? quote(done[0]) : `${done.length} reminders`} until ${new Date(at).toLocaleString()}`)
        return { snoozed: done.length, at: localIso(at) }
      }
      case 'set_cover': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        const cover = String(a.cover ?? '')
        if (!COVERS.includes(cover)) return { error: 'Unknown cover' }
        let key: string | null = null
        if (cover === 'image') {
          const img = n.attachments.find((x) => x.type === 'IMAGE' || x.type === 'DRAWING')
          if (!img) return { error: 'That note has no image. Pick a gradient instead.' }
          key = `img:${img.id}`
        } else if (cover !== 'none') key = `grad:${cover}`
        if ((n.coverKey ?? null) === key) return { unchanged: true }
        await remember(fx, n, port)
        await port.save({ ...n, coverKey: key }, 'Cover set by AI')
        addSource(fx, n.id)
        fx.actions.push(key ? `Gave ${quote(n)} ${cover === 'image' ? 'its image' : `the ${cover} gradient`} as a cover` : `Removed the cover from ${quote(n)}`)
        return { cover }
      }
      case 'saved_searches': {
        const list = port.savedSearches()
        const action = String(a.action ?? '')
        const shown = (x: SavedSearch) => ({ name: x.name, query: x.query, tag: x.tagId ? port.tagPath(x.tagId).replace(/ › /g, '/') : null, color: x.color })
        if (action === 'list') return { searches: list.map(shown) }
        const name = str(a.name)?.trim() ?? ''
        if (action === 'delete') {
          const hit = list.find((x) => x.name.toLowerCase() === name.toLowerCase())
          if (!hit) return { error: 'No saved search has that name. Use list.' }
          fx.searchesBefore ??= list
          await port.setSavedSearches(list.filter((x) => x.id !== hit.id))
          fx.actions.push(`Deleted the saved search “${hit.name}”`)
          return { deleted: hit.name }
        }
        if (action !== 'save') return { error: 'Unknown action' }
        const query = str(a.query)?.trim() ?? ''
        const tagText = str(a.tag)?.trim()
        const [tagId] = tagText ? findTagIds(port, [tagText]) : []
        if (tagText && !tagId) return { error: 'No tag has that name. Use list_tags.' }
        const color = str(a.color) && colorKeys.includes(String(a.color)) ? String(a.color) : null
        if (!query && !tagId && !color) return { error: 'Give some words, a tag or a color to search for.' }
        const item: SavedSearch = { id: crypto.randomUUID(), name: (name || query || 'My search').slice(0, 60), query, type: 'all', color, tagId: tagId ?? null, date: 'any' }
        fx.searchesBefore ??= list
        await port.setSavedSearches([...list, item])
        fx.actions.push(`Saved the search “${item.name}”`)
        return { saved: shown(item) }
      }
      case 'app_settings': {
        const now = port.settings()
        if (a.action === 'list') return { settings: now, choices: SETTINGS }
        if (a.action !== 'change') return { error: 'Unknown action' }
        const name = String(a.setting ?? '')
        const value = String(a.value ?? '').trim().toLowerCase()
        if (!SETTINGS[name]) return { error: 'You can\'t change that setting. Security settings are only changed by the user.' }
        if (!SETTINGS[name].includes(value)) return { error: `${name} can be ${SETTINGS[name].join(', ')}` }
        if (now[name] === value) return { unchanged: true }
        fx.settingsBefore ??= {}
        if (!(name in fx.settingsBefore)) fx.settingsBefore[name] = now[name]
        await port.setSetting(name, value)
        fx.actions.push(`Set ${name.replace(/_/g, ' ')} to ${value}`)
        return { [name]: value }
      }
      case 'sync_now': {
        const result = await port.syncNow()
        fx.actions.push(result)
        return { result }
      }
      case 'place_reminder': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        const clear = { locationName: null, locationAddress: null, locationLat: null, locationLng: null, isGeofenceActive: false }
        if (a.action === 'remove') {
          if (!n.locationName && !n.locationAddress && n.locationLat == null) return { unchanged: true }
          await remember(fx, n, port)
          await port.save({ ...n, ...clear }, 'Place removed by AI')
          addSource(fx, n.id)
          fx.actions.push(`Removed the place from ${quote(n)}`)
          return { removed: true }
        }
        if (a.action !== 'set') return { error: 'Unknown action' }
        const place = str(a.place)?.trim() || null
        const address = str(a.address)?.trim() || null
        const lat = typeof a.lat === 'number' && Math.abs(a.lat) <= 90 ? a.lat : null
        const lng = typeof a.lng === 'number' && Math.abs(a.lng) <= 180 ? a.lng : null
        if (!place && !address && (lat == null || lng == null)) return { error: 'Give a place, an address or coordinates.' }
        const radius = Math.min(5000, Math.max(50, Math.round(Number(a.radius_m ?? n.locationRadiusMeters ?? 150)) || 150))
        const geo = lat != null && lng != null
        await remember(fx, n, port)
        await port.save({ ...n, locationName: place, locationAddress: address, locationLat: geo ? lat : null, locationLng: geo ? lng : null, locationRadiusMeters: radius, isGeofenceActive: geo }, 'Place set by AI')
        addSource(fx, n.id)
        fx.actions.push(`Added the place ${place ?? address ?? `${lat}, ${lng}`} to ${quote(n)}`)
        return { place, address, lat: geo ? lat : null, lng: geo ? lng : null, radius_m: radius, arrivalAlert: geo }
      }
      case 'shared_lists': {
        const links = port.sharedLists()
        const label = (id: string) => { const n = port.notes().find((x) => x.id === id); return n ? title(n) : 'A list' }
        if (a.action === 'list') return { lists: links.map((l) => ({ id: l.noteId, title: label(l.noteId), sharedWith: l.sharedWith, startedHere: l.isOwner })) }
        const id = str(a.id)?.trim() || null
        if (id && !links.some((l) => l.noteId === id)) return { error: 'That note isn\'t a shared list. Use list.' }
        if (a.action === 'sync') {
          const result = await port.syncShared(id)
          fx.actions.push(result)
          return { result }
        }
        if (a.action !== 'stop') return { error: 'Unknown action' }
        if (!id) return { error: 'Give the id of the list to stop sharing.' }
        const link = links.find((l) => l.noteId === id)!
        const ok = confirm ? await confirm({ title: `Stop sharing “${label(id)}”?`, lines: [link.sharedWith ? `It stops updating for ${link.sharedWith}.` : 'It stops updating on other devices.', 'The note stays here. Undo can\'t restart sharing.'] }) : true
        if (!ok) return DECLINED
        await port.stopSharing(id)
        addSource(fx, id)
        ;(fx.permanent ??= []).push(`stopped sharing “${label(id)}”`)
        fx.actions.push(`Stopped sharing “${label(id)}”`)
        return { stopped: true }
      }
      case 'journal_entry': {
        const r = await port.journal()
        if (r.created) fx.created.push(r.id)
        fx.open = r.id
        addSource(fx, r.id)
        return { id: r.id, created: r.created }
      }
      case 'random_note': {
        const pool = port.notes().filter((n) => !n.isTrashed && !n.isArchived && !hidden(port, n) && !isHabit(n))
        if (!pool.length) return { error: 'There are no notes yet.' }
        const n = pool[Math.floor(Math.random() * pool.length)]
        fx.open = n.id
        addSource(fx, n.id)
        return { opened: summary(n, port) }
      }
      case 'daily_note': {
        const r = await port.dailyNote()
        if (r.created) fx.created.push(r.id)
        fx.open = r.id
        addSource(fx, r.id)
        const n = port.notes().find((x) => x.id === r.id)
        if (r.created && n) fx.actions.push(`Started today's daily note ${quote(n)}`)
        return { id: r.id, created: r.created }
      }
      case 'open_screen': {
        const screen = String(a.screen ?? '')
        if (!(SCREENS as readonly string[]).includes(screen)) return { error: 'Unknown screen' }
        fx.screen = screen
        return { opened: screen }
      }
      case 'filter_by_color': {
        const raw = str(a.color)?.trim() ?? ''
        if (!raw || /^(all|any|clear)$/i.test(raw)) {
          fx.colorFilter = ''
          fx.screen = 'notes'
          fx.actions.push('Cleared the colour filter')
          return { color: 'all', opened: 'notes' }
        }
        const key = resolveColorKey(raw)
        if (!key) return { error: `Unknown colour “${raw}”. Choose from all, ${colorKeys.join(', ')}.` }
        const count = port.notes().filter((n) => !n.isTrashed && !n.isArchived && !hidden(port, n) && noteColor(n.colorKey).key === key).length
        const name = noteColor(key).name
        fx.colorFilter = key
        fx.screen = 'notes'
        fx.actions.push(`Filtered notes to ${name} (${key})`)
        return { color: key, name, count, opened: 'notes' }
      }
      case 'open_capture': {
        const action = str(a.action)?.trim().toLowerCase() ?? ''
        if (!(CAPTURE_ACTIONS as readonly string[]).includes(action)) {
          return { error: `Unknown capture action. Choose from ${CAPTURE_ACTIONS.join(', ')}.` }
        }
        fx.capture = action
        const labels: Record<string, string> = {
          photo: 'Opened the camera to take a photo',
          video: 'Opened the camera to record a video',
          scan: 'Opened the document scanner',
          ocr: 'Opened text from photo',
          voice: 'Opened the voice recorder',
          sketch: 'Opened a new sketch',
          clipboard: 'Checked the clipboard to save a note',
        }
        fx.actions.push(labels[action] ?? 'Opened capture')
        return { opened: action }
      }
      case 'export_notes': {
        const action = str(a.action)?.trim().toLowerCase() ?? ''
        if (action === 'import_keep') {
          fx.screen = 'import'
          fx.actions.push('Opened Google Keep import')
          return { opened: 'import' }
        }
        if (action === 'json_backup') {
          const ok = confirm ? await confirm({
            title: 'Export a JSON backup of your notes?',
            lines: ['Every note and tag will be written to a backup file.', 'Locked and password-protected notes stay encrypted.'],
          }) : true
          if (!ok) return DECLINED
          const result = port.exportNotes ? await port.exportNotes('json_backup') : 'Export isn\'t available here.'
          fx.actions.push(result)
          return { exported: 'json_backup', result }
        }
        if (action === 'markdown_zip') {
          const locked = port.notes().filter((n) => !n.isTrashed && isPrivate(n)).length
          const lines = [
            'Every non-private note and its attachments will be written as plain Markdown files in a .zip.',
            locked > 0 ? `${locked} locked note${locked === 1 ? ' is' : 's are'} left out.` : 'Locked and password-protected notes are always left out.',
          ]
          const ok = confirm ? await confirm({ title: 'Export your notes as Markdown .zip?', lines }) : true
          if (!ok) return DECLINED
          const result = port.exportNotes ? await port.exportNotes('markdown_zip') : 'Export isn\'t available here.'
          fx.actions.push(result)
          return { exported: 'markdown_zip', locked_notes_excluded: locked, result }
        }
        return { error: 'Unknown action' }
      }
      case 'lock_screen': {
        if (!port.supportsLockScreen?.()) return { error: 'Lock-screen notes are only available on Android phones.' }
        const action = str(a.action)?.trim().toLowerCase() ?? ''
        const isOnLock = (n: Note) => (n as Note & { pinnedToLockScreen?: boolean }).pinnedToLockScreen === true
        if (action === 'list') {
          const pinned = port.notes().filter((n) => !n.isTrashed && !isPrivate(n) && isOnLock(n))
          return { count: pinned.length, notes: pinned.map((n) => summary(n, port)) }
        }
        if (action === 'pin') {
          const id = str(a.id)?.trim() ?? ''
          if (!id) return { error: 'Give the note id to pin to the lock screen.' }
          const n = port.notes().find((x) => x.id === id)
          if (!n) return { error: 'No note has that id.' }
          if (isPrivate(n)) return { error: 'Vault and password-protected notes can\'t be shown on the lock screen.' }
          if (n.isTrashed) return { error: 'That note is in the trash. Restore it first.' }
          if (isOnLock(n)) return { unchanged: true, pinned: true }
          const ok = confirm ? await confirm({
            title: `Show ${quote(n)} on your lock screen?`,
            lines: ['Anyone who picks up your phone can read this note without unlocking it.'],
          }) : true
          if (!ok) return DECLINED
          fx.lockScreenBefore ??= {}
          if (!(n.id in fx.lockScreenBefore)) fx.lockScreenBefore[n.id] = false
          await port.setLockScreen?.(n.id, true)
          addSource(fx, n.id)
          fx.actions.push(`Pinned ${quote(n)} to the lock screen`)
          return { pinned: true, id: n.id }
        }
        if (action === 'unpin') {
          const id = str(a.id)?.trim() ?? ''
          if (!id) return { error: 'Give the note id to remove from the lock screen.' }
          const n = port.notes().find((x) => x.id === id)
          if (!n) return { error: 'No note has that id.' }
          if (isPrivate(n)) return { error: 'Vault and password-protected notes aren\'t shown on the lock screen.' }
          if (!isOnLock(n)) return { unchanged: true, pinned: false }
          fx.lockScreenBefore ??= {}
          if (!(n.id in fx.lockScreenBefore)) fx.lockScreenBefore[n.id] = true
          await port.setLockScreen?.(n.id, false)
          addSource(fx, n.id)
          fx.actions.push(`Removed ${quote(n)} from the lock screen`)
          return { pinned: false, id: n.id }
        }
        return { error: 'Unknown action' }
      }
      case 'text_cleanup': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        if (n.isTrashed) return { error: 'That note is in the trash. Restore it first.' }
        const action = str(a.action)?.trim().toLowerCase() ?? ''
        if (action === 'calculate') {
          const hits = detectInText(n.body)
          if (!hits.length) return { error: `No calculations or unit conversions found in ${quote(n)}.` }
          let body = n.body
          for (const h of hits) body = applyMathResult(body, h)
          await remember(fx, n, port, true)
          await port.save({ ...n, body }, 'Calculated by AI')
          addSource(fx, n.id)
          fx.actions.push(`Calculated ${hits.length} expression${hits.length === 1 ? '' : 's'} in ${quote(n)}`)
          return { calculated: hits.length, results: hits.map((h) => `${h.expression} = ${h.formattedValue}`) }
        }
        const next =
          action === 'sort_lines' ? sortLines(n.body)
          : action === 'deduplicate_lines' ? deduplicateLines(n.body)
          : action === 'clean_blank_lines' ? cleanBlankLines(n.body)
          : action === 'to_bullets' ? convertListStyle(n.body, 'bullets')
          : action === 'to_numbered' ? convertListStyle(n.body, 'numbered')
          : action === 'to_tasks' ? convertListStyle(n.body, 'tasks')
          : null
        if (next == null) return { error: 'Unknown action' }
        if (next === n.body) return { unchanged: true }
        await remember(fx, n, port, true)
        await port.save({ ...n, body: next }, 'Text cleanup by AI')
        addSource(fx, n.id)
        fx.actions.push(`Tidied ${quote(n)} (${action.replace(/_/g, ' ')})`)
        return { updated: true, action }
      }
      case 'plan_steps': {
        const raw = (Array.isArray(a.steps) ? a.steps : []).filter((p): p is Record<string, unknown> => !!p && typeof p === 'object')
        const steps = raw.map((p) => ({ step: str(p.step)?.trim() ?? '', doable: p.doable === true, why: str(p.why_not)?.trim() ?? '', workaround: str(p.workaround)?.trim() ?? '' })).filter((p) => p.step)
        if (!steps.length) return { error: 'Give the steps.' }
        const cant = steps.filter((p) => !p.doable)
        for (const p of cant) if (!fx.wishes.includes(p.step)) fx.wishes.push(p.step)
        const runnable = steps.filter((p) => p.doable || p.workaround)
        const lines = steps.map((p) => p.doable ? `✓ ${p.step}` : `✗ ${p.step}${p.why ? ` (${p.why})` : ''}${p.workaround ? `. Instead: ${p.workaround}` : ''}`)
        if (!runnable.length) return { approved: false, message: 'None of these steps can be done. Tell the user in one plain line what the app can\'t do yet; it is on their AI wish list.', wish_list: cant.map((p) => p.step) }
        const approval: Approval = { kind: 'plan', title: cant.length ? `I can do ${runnable.length} of ${steps.length} steps` : `Plan: ${plural(steps.length, 'step')}`, lines, pickable: steps.map((p) => runnable.includes(p)) }
        const ok = confirm ? await confirm(approval) : true
        if (!ok) return DECLINED
        // The card lets the user untick steps; only the ticked ones run.
        const ticked = runnable.filter((p) => approval.picked?.[steps.indexOf(p)] !== false)
        const unticked = runnable.filter((p) => !ticked.includes(p))
        if (!ticked.length) return DECLINED
        fx.planApproved = true
        return {
          approved: true,
          do_now: ticked.map((p) => (p.doable ? p.step : p.workaround)),
          ...(unticked.length ? { user_unticked: unticked.map((p) => p.step), note: 'The user unticked these; don\'t do them.' } : {}),
          ...(cant.length ? { skip: cant.filter((p) => !p.workaround).map((p) => p.step), message: 'Do only do_now. In your reply say in one plain line which steps were skipped and that they are on the AI wish list.' } : {}),
        }
      }
      case 'merge_notes': {
        const ids = [...new Set(strs(a.ids))]
        if (ids.length < 2) return { error: 'Give two or more note ids.' }
        const notes: Note[] = []
        for (const id of ids) {
          const n = readable(port, id)
          if (typeof n === 'string') return { error: `${id}: ${n}` }
          if (n.isTrashed) return { error: `${quote(n)} is in the trash. Restore it first.` }
          notes.push(n)
        }
        if (notes.some((n) => n.sensitiveKey)) return { error: 'Notes with their own password can\'t be merged. Move items between them instead.' }
        notes.sort(byCreated)
        const t = str(a.title)?.trim() || notes.find((n) => n.title.trim())?.title.trim() || ''
        const locked = notes.some((n) => n.isLocked)
        const keep = a.keep_originals === true
        const ok = await askWith(confirm, fx, {
          title: `Merge ${notes.length} notes into “${t || 'Untitled'}”?`,
          lines: [...notes.map(quote), keep ? 'The originals are kept.' : 'The originals go to the trash.'],
        })
        if (!ok) return DECLINED
        const c = combine(notes, t)
        const attachments = await port.copyAttachments(notes.flatMap((n) => n.attachments).sort(byCreated))
        const merged = await port.create({
          title: t, body: c.body, noteType: c.noteType, colorKey: notes[0].colorKey, tagIds: c.tagIds,
          checklist: c.checklist.map((x, i) => newChecklistItem(x.text, { isChecked: x.isChecked, indentLevel: x.indentLevel, sortOrder: i })),
          attachments, isLocked: locked,
        }, `Merged ${notes.length} notes by AI`)
        fx.created.push(merged.id)
        addSource(fx, merged.id)
        if (!keep) for (const n of notes) await trashOriginal(fx, n, port, 'Merged by AI')
        fx.actions.push(`Merged ${notes.length} notes into ${quote(merged)}${keep ? '' : '; the originals are in the trash'}`)
        return { merged: detail(merged, port), originals: keep ? 'kept' : 'moved to trash' }
      }
      case 'organize_overview': return organizeOverview(port)
      case 'summarize_notes': {
        const ids = [...new Set(strs(a.ids))]
        if (!ids.length) return { error: 'Give the note ids to summarise.' }
        const notes: Note[] = []
        for (const id of ids) {
          const n = readable(port, id)
          if (typeof n === 'string') return { error: `${id}: ${n}` }
          notes.push(n)
        }
        if (notes.some((n) => n.sensitiveKey)) return { error: 'Notes with their own password can\'t be summarised into a new note.' }
        notes.sort(byCreated)
        const t = str(a.title)?.trim() || 'Summary'
        const items = strs(a.items).map((x) => x.trim()).filter(Boolean)
        const text = str(a.text) ?? ''
        if (!text.trim() && !items.length) return { error: 'Write the summary in text (or items).' }
        const attachments = await port.copyAttachments(notes.flatMap((n) => n.attachments).sort(byCreated))
        const made = await port.create({
          title: t, body: text, noteType: items.length ? 'CHECKLIST' : 'TEXT', tagIds: [...new Set(notes.flatMap((n) => n.tagIds))],
          checklist: items.map((x, i) => newChecklistItem(x, { sortOrder: i })), attachments, isLocked: notes.some((n) => n.isLocked),
        }, `Summary of ${plural(notes.length, 'note')} by AI`)
        fx.created.push(made.id)
        addSource(fx, made.id)
        fx.actions.push(`Wrote ${quote(made)} from ${plural(notes.length, 'note')}`)
        const want = str(a.originals) ?? 'ask'
        const live = notes.filter((n) => !n.isTrashed)
        let trash = want === 'trash'
        if (want === 'ask' && live.length && confirm) {
          trash = await confirm({
            title: `Keep the ${live.length === 1 ? 'original note' : `${live.length} original notes`}?`,
            lines: live.map(quote), kind: 'question', yes: 'Move them to Trash', no: 'Keep them',
          })
        }
        if (trash) for (const n of live) await trashOriginal(fx, n, port, 'Summarised by AI')
        if (trash && live.length) fx.actions.push(`Moved ${plural(live.length, 'original')} to the trash`)
        return { created: detail(made, port), originals: trash ? 'moved to trash' : 'kept' }
      }
      case 'split_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        if (n.isTrashed) return { error: 'That note is in the trash. Restore it first.' }
        if (n.sensitiveKey) return { error: 'A note with its own password can\'t be split. Move items out of it instead.' }
        const keep = a.keep_original === true
        const raw = (Array.isArray(a.parts) ? a.parts : []).filter((p): p is Record<string, unknown> => !!p && typeof p === 'object')
        if (raw.length < (keep ? 1 : 2)) return { error: 'Give two or more parts.' }
        const taken = new Set<number>()
        const parts = raw.map((p) => ({ title: str(p.title)?.trim() ?? '', body: str(p.body) ?? '', items: strs(p.items), atts: positions(p.attachments, n.attachments.length, taken) }))
        if (parts.some((p) => !p.title && !p.body.trim() && !p.items.length && !p.atts.length)) return { error: 'Every part needs a title, body, items or attachments.' }
        n.attachments.forEach((_, i) => { if (!taken.has(i)) parts[0].atts.push(i) })
        const ok = await askWith(confirm, fx, {
          title: `Split ${quote(n)} into ${plural(parts.length, 'note')}?`,
          lines: [...parts.map((p) => `“${p.title || short(p.body || p.items[0] || 'Untitled', 60)}”${p.items.length ? ` · ${plural(p.items.length, 'item')}` : ''}${p.atts.length ? ` · ${plural(p.atts.length, 'attachment')}` : ''}`), keep ? 'The original is kept.' : 'The original goes to the trash.'],
        })
        if (!ok) return DECLINED
        const source = sortedChecklist(n)
        const made: Note[] = []
        for (const p of parts) {
          const attachments = await port.copyAttachments(p.atts.sort((x, y) => x - y).map((i) => n.attachments[i]))
          const part = await port.create({
            title: p.title, body: p.body, noteType: p.items.length ? 'CHECKLIST' : 'TEXT',
            checklist: itemsFrom(p.items, source), tagIds: [...n.tagIds], colorKey: n.colorKey, attachments, isLocked: n.isLocked,
          }, `Split from “${title(n)}” by AI`)
          fx.created.push(part.id)
          addSource(fx, part.id)
          made.push(part)
        }
        if (!keep) await trashOriginal(fx, n, port, 'Split by AI')
        fx.actions.push(`Split ${quote(n)} into ${made.map(quote).join(', ')}${keep ? '' : '; the original is in the trash'}`)
        return { created: made.map((m) => summary(m, port)), original: keep ? 'kept' : 'moved to trash' }
      }
      case 'move_items': {
        const from = readable(port, a.from)
        if (typeof from === 'string') return { error: `from: ${from}` }
        const to = readable(port, a.to)
        if (typeof to === 'string') return { error: `to: ${to}` }
        if (from.id === to.id) return { error: 'from and to are the same note.' }
        if (from.isTrashed || to.isTrashed) return { error: 'One of those notes is in the trash. Restore it first.' }
        const words = strs(a.items).map((w) => w.toLowerCase())
        const fromItems = sortedChecklist(from)
        const moving = fromItems.filter((c) => words.some((w) => c.text.toLowerCase().includes(w)))
        if (words.length && !moving.length) return { error: 'No checklist item in that note contains those words.' }
        const text = str(a.text)?.trim() ?? ''
        if (text && !from.body.includes(text)) return { error: 'That text isn\'t in the note word for word. Copy it exactly from get_note.' }
        const atts = positions(a.attachments, from.attachments.length)
        if (!moving.length && !text && !atts.length) return { error: 'Give items, text or attachments to move.' }
        const what = [moving.length ? plural(moving.length, 'item') : '', text ? `the text “${short(text, 60)}”` : '', atts.length ? plural(atts.length, 'attachment') : ''].filter(Boolean)
        const ok = await askWith(confirm, fx, {
          title: `Move ${what.join(', ')} from ${quote(from)} to ${quote(to)}?`,
          lines: [...moving.slice(0, 8).map((c) => `${c.isChecked ? '☑' : '☐'} ${c.text}`), ...(moving.length > 8 ? [`…and ${moving.length - 8} more`] : [])],
        })
        if (!ok) return DECLINED
        await remember(fx, from, port, true)
        await remember(fx, to, port, true)
        const movedIds = new Set(moving.map((c) => c.id))
        const movedAtts = atts.map((i) => from.attachments[i])
        const nextFrom: Note = {
          ...from,
          checklist: fromItems.filter((c) => !movedIds.has(c.id)).map((c, i) => ({ ...c, sortOrder: i })),
          body: text ? from.body.replace(text, '').replace(/\n{3,}/g, '\n\n').trim() : from.body,
          attachments: from.attachments.filter((x) => !movedAtts.includes(x)),
        }
        const toItems = sortedChecklist(to).map((c) => ({ ...c }))
        let body = to.body
        const addText = (t: string) => { body = body.trim() ? `${body.replace(/\s+$/, '')}\n\n${t}` : t }
        if (moving.length && to.noteType === 'CHECKLIST') {
          moving.forEach((c, i) => toItems.push(newChecklistItem(c.text, { isChecked: c.isChecked, indentLevel: c.indentLevel, sortOrder: toItems.length + i })))
        } else if (moving.length) addText(moving.map((c) => `${'  '.repeat(c.indentLevel)}- [${c.isChecked ? 'x' : ' '}] ${c.text}`).join('\n'))
        if (text) addText(text)
        const nextTo: Note = { ...to, body, checklist: toItems.map((c, i) => ({ ...c, sortOrder: i })), attachments: [...to.attachments, ...movedAtts] }
        await port.save(nextFrom, 'Moved out by AI')
        await port.save(nextTo, 'Moved in by AI')
        addSource(fx, to.id)
        addSource(fx, from.id)
        fx.actions.push(`Moved ${what.join(', ')} from ${quote(from)} to ${quote(to)}`)
        return { moved: { items: moving.length, text: !!text, attachments: movedAtts.length }, from: detail(nextFrom, port), to: detail(nextTo, port) }
      }
      case 'search_notes': return searchNotes(port, a)
      case 'get_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        return detail(n, port)
      }
      case 'list_tags': {
        const notes = port.notes().filter((n) => !n.isTrashed && !hidden(port, n))
        return { tags: port.tags().map((t) => ({ tag: port.tagPath(t.id).replace(/ › /g, '/'), notes: notes.filter((n) => n.tagIds.includes(t.id)).length })).sort((x, y) => x.tag.localeCompare(y.tag)) }
      }
      case 'create_note': {
        const items = strs(a.items)
        const reminder = str(a.reminder) ? parseLocalTime(String(a.reminder)) : null
        if (str(a.reminder) && reminder == null) return { error: 'reminder must be YYYY-MM-DDTHH:MM' }
        const t = str(a.title)?.trim() ?? ''
        const body = str(a.body) ?? ''
        if (!t && !body.trim() && !items.length) return { error: 'Give a title, body or items.' }
        const n = await port.create({
          title: t, body,
          noteType: items.length ? 'CHECKLIST' : 'TEXT',
          checklist: items.map((text, i) => newChecklistItem(text, { sortOrder: i })),
          tagIds: await tagIds(port, strs(a.tags)),
          colorKey: a.color ? noteColor(String(a.color)).key : 'DEFAULT',
          isPinned: a.pinned === true,
          reminderTimeMillis: reminder,
        }, 'Created by AI')
        fx.created.push(n.id)
        addSource(fx, n.id)
        fx.actions.push(`Created ${quote(n)}${reminder ? ` with a reminder for ${new Date(reminder).toLocaleString()}` : ''}`)
        return { created: summary(n, port) }
      }
      case 'update_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        if (n.isTrashed) return { error: 'That note is in the trash. Restore it first.' }
        await remember(fx, n, port, true)
        const next: Note = { ...n, checklist: sortedChecklist(n).map((c) => ({ ...c })) }
        const changes: string[] = []
        if (str(a.title) != null) { next.title = String(a.title); changes.push('title') }
        if (str(a.body) != null) { next.body = String(a.body); changes.push('text') }
        if (str(a.append_text)?.trim()) { next.body = next.body.trim() ? `${next.body.replace(/\s+$/, '')}\n\n${a.append_text}` : String(a.append_text); changes.push('text') }
        const items = Array.isArray(a.items) ? strs(a.items) : null
        if (items) { next.noteType = 'CHECKLIST'; next.checklist = items.map((text, i) => newChecklistItem(text, { sortOrder: i })); changes.push('list') }
        const add = strs(a.add_items)
        if (add.length) {
          next.noteType = 'CHECKLIST'
          next.checklist = [...next.checklist, ...add.map((text, i) => newChecklistItem(text, { sortOrder: next.checklist.length + i }))]
          changes.push(`${add.length} item${add.length === 1 ? '' : 's'} added`)
        }
        const mark = (words: string[], checked: boolean) => {
          let count = 0
          for (const w of words.map((x) => x.toLowerCase())) {
            for (const c of next.checklist) if (c.text.toLowerCase().includes(w) && c.isChecked !== checked) { c.isChecked = checked; count++ }
          }
          return count
        }
        const ticked = mark(strs(a.check_items), true)
        const unticked = mark(strs(a.uncheck_items), false)
        if (ticked) changes.push(`${ticked} ticked`)
        if (unticked) changes.push(`${unticked} unticked`)
        if (a.color) { next.colorKey = noteColor(String(a.color)).key; changes.push('color') }
        if (!changes.length) return { error: 'Nothing to change: give title, body, append_text, items, add_items, check_items, uncheck_items or color.' }
        await port.save(next, 'Changed by AI')
        addSource(fx, n.id)
        fx.actions.push(`Updated ${quote(next)} (${[...new Set(changes)].join(', ')})`)
        return { updated: detail(next, port) }
      }
      case 'tag_notes': {
        const add = strs(a.add)
        const remove = strs(a.remove)
        const addIds = await trackTags(fx, port, () => tagIds(port, add))
        const removeIds = findTagIds(port, remove)
        const done: string[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          await remember(fx, n, port)
          const tags = [...new Set([...(a.clear === true ? [] : n.tagIds.filter((t) => !removeIds.includes(t))), ...addIds])]
          if (tags.length === n.tagIds.length && tags.every((t) => n.tagIds.includes(t))) continue
          await port.save({ ...n, tagIds: tags }, 'Tagged by AI')
          addSource(fx, n.id)
          done.push(quote(n))
        }
        if (!done.length) return { unchanged: true, message: 'Those notes already had those tags, or couldn\'t be changed.' }
        const cleared = a.clear === true ? 'Cleared the tags' : ''
        fx.actions.push(`${[cleared, add.length ? `Tagged ${add.join(', ')}` : '', remove.length && !cleared ? `removed ${remove.join(', ')}` : ''].filter(Boolean).join(', ') || 'Changed tags'} on ${done.length === 1 ? done[0] : `${done.length} notes`}`)
        return { changed: done.length }
      }
      case 'set_reminder': {
        const at = str(a.at)?.trim() ? parseLocalTime(String(a.at)) : null
        if (str(a.at)?.trim() && at == null) return { error: 'at must be YYYY-MM-DDTHH:MM' }
        const done: Note[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          await remember(fx, n, port)
          await port.save({ ...n, reminderTimeMillis: at }, at ? 'Reminder set by AI' : 'Reminder cleared by AI')
          addSource(fx, n.id)
          done.push(n)
        }
        if (!done.length) return { error: 'None of those notes could be changed.' }
        const which = done.length === 1 ? quote(done[0]) : `${done.length} notes`
        fx.actions.push(at ? `Reminder on ${which} for ${new Date(at).toLocaleString()}` : `Cleared the reminder on ${which}`)
        return { changed: done.length, at: at ? localIso(at) : null }
      }
      case 'organize_notes': {
        const action = String(a.action ?? '')
        const done: Note[] = []
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          await remember(fx, n, port)
          const patch: Partial<Note> =
            action === 'pin' ? { isPinned: true, isArchived: false }
            : action === 'unpin' ? { isPinned: false }
            : action === 'archive' ? { isArchived: true, isPinned: false }
            : action === 'unarchive' ? { isArchived: false }
            : action === 'trash' ? { isTrashed: true, isPinned: false, trashedAt: Date.now() }
            : action === 'restore' ? { isTrashed: false, trashedAt: null }
            : {}
          if (!Object.keys(patch).length) return { error: 'Unknown action' }
          await port.save({ ...n, ...patch }, 'Organised by AI')
          if (action !== 'trash') addSource(fx, n.id)
          done.push(n)
        }
        if (!done.length) return { error: 'None of those notes could be changed.' }
        const verb: Record<string, string> = { pin: 'Pinned', unpin: 'Unpinned', archive: 'Archived', unarchive: 'Unarchived', trash: 'Moved to trash', restore: 'Restored' }
        fx.actions.push(`${verb[action]} ${done.length === 1 ? quote(done[0]) : `${done.length} notes`}`)
        return { changed: done.length }
      }
      case 'show_notes': {
        let shown = 0
        for (const id of strs(a.ids)) {
          const n = readable(port, id)
          if (typeof n === 'string') continue
          addSource(fx, n.id)
          shown++
        }
        return { shown }
      }
      case 'open_note': {
        const n = readable(port, a.id)
        if (typeof n === 'string') return { error: n }
        fx.open = n.id
        addSource(fx, n.id)
        return { opened: true }
      }
      default: return { error: `Unknown tool ${call.name}` }
    }
  } catch (e) {
    return { error: (e as Error).message || 'That didn\'t work.' }
  }
}

/** Puts every note this turn touched back the way it was, and trashes the notes it created. */
export async function undoEffects(fx: TurnEffects, port: NotesPort) {
  // Tags this turn deleted come back first (with new ids), so notes can get them again.
  const idMap = new Map<string, string>()
  for (const d of [...(fx.tagsDeleted ?? [])].reverse()) {
    const parent = d.tag.parentId ? (idMap.get(d.tag.parentId) ?? d.tag.parentId) : null
    const back = parent && port.tags().some((t) => t.id === parent)
      ? await port.ensureTag(`${port.tagPath(parent).replace(/ › /g, '/')}/${d.tag.name}`)
      : await port.ensureTag(d.path)
    if (back) idMap.set(d.tag.id, back.id)
  }
  const mapId = (id: string) => idMap.get(id) ?? id
  for (const id of fx.templatesCreated ?? []) await port.deleteTemplate(id)
  for (const t of [...(fx.pinToggles ?? [])].reverse()) if (port.tags().some((x) => x.id === mapId(t.tagId))) await port.togglePinInTag(t.noteId, mapId(t.tagId))
  for (const t of fx.tagsBefore ?? []) if (port.tags().some((x) => x.id === t.id)) await port.updateTag(t.id, { name: t.name, parentId: t.parentId ? mapId(t.parentId) : null })
  if (fx.searchesBefore) await port.setSavedSearches(fx.searchesBefore)
  for (const [name, value] of Object.entries(fx.settingsBefore ?? {})) await port.setSetting(name, value)
  for (const [id, wasPinned] of Object.entries(fx.lockScreenBefore ?? {})) await port.setLockScreen?.(id, wasPinned)
  for (const before of fx.before) {
    const b = idMap.size ? { ...before, tagIds: before.tagIds.map(mapId), pinnedInTags: (before.pinnedInTags ?? []).map(mapId) } : before
    await port.save(b, 'Undid AI change')
    await port.restoreWhenDone(b)
  }
  for (const id of fx.created) {
    const n = port.notes().find((x) => x.id === id)
    if (n && !n.isTrashed) await port.save({ ...n, isTrashed: true, isPinned: false, trashedAt: Date.now() }, 'Undid AI change')
  }
  // Tags this turn made go again, when nothing uses them any more.
  let left = [...new Set(fx.tagsCreated ?? [])]
  while (left.length) {
    const used = new Set(port.notes().flatMap((n) => n.tagIds))
    const free = left.filter((id) => port.tags().some((t) => t.id === id) && !port.tags().some((t) => t.parentId === id) && !used.has(id))
    if (!free.length) break
    for (const id of free) await port.deleteTag(id)
    left = left.filter((id) => !free.includes(id))
  }
}
