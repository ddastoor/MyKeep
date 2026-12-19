// Data model shared with the Android app. Field names match the Room entities and the
// Google Drive sync bundle (GoogleDriveSyncManager.kt), so a bundle written by either app
// can be read by the other.

export type NoteType = 'TEXT' | 'CHECKLIST'
export type AttachmentType = 'IMAGE' | 'DRAWING' | 'VOICE' | 'LINK_PREVIEW' | 'DOCUMENT' | 'VIDEO'

export interface ChecklistItem {
  id: string
  text: string
  isChecked: boolean
  sortOrder: number
  indentLevel: number
}

export interface Attachment {
  id: string
  type: AttachmentType
  caption: string
  mimeType: string
  durationMs: number
  createdAt: number
  transcript: string
  /** For LINK_PREVIEW: the URL (Android keeps it in localPath). */
  url?: string
}

export interface Note {
  id: string
  title: string
  body: string
  noteType: NoteType
  colorKey: string
  isPinned: boolean
  isArchived: boolean
  isTrashed: boolean
  isLocked: boolean
  reminderTimeMillis: number | null
  locationName: string | null
  locationAddress: string | null
  locationLat: number | null
  locationLng: number | null
  locationRadiusMeters: number
  isGeofenceActive: boolean
  sourceFingerprint: string | null
  recurrenceRule: string | null
  nextResetAt: number | null
  lastResetAt: number | null
  createdAt: number
  updatedAt: number
  lastOpenedAt: number
  /** `<salt>|<wrapped key>` for a sensitive note (own password). */
  sensitiveKey: string | null
  sourceUrl: string | null
  sourceLabel: string | null
  /** What happens once the note is done (Android): null keeps it, "ARCHIVE", or "SELF_DESTRUCT". */
  whenDone: string | null
  /** After this date the note counts as done even if nothing was ticked. */
  expiresAt: number | null
  /** When the note was marked done. */
  doneAt: number | null
  /** When a self-destructing note moves to Trash. */
  destructAt: number | null
  /** Tag ids this note is pinned in: it sits at the top of those tag views. */
  pinnedInTags: string[]
  /** Which device last changed the note, e.g. "Pixel 8" or "Web (Chrome on Windows)". */
  lastEditedBy: string | null
  /** The other side of a sync conflict (JSON, see domain/reliability.ts), or null. */
  conflict: string | null
  /** Changed here since the last successful sync. Kept on this device only (never synced). */
  dirty?: boolean
  /** When the note was trashed; used to empty the trash after 7 days. Web only. */
  trashedAt?: number | null
  checklist: ChecklistItem[]
  tagIds: string[]
  attachments: Attachment[]
  /** Card cover: `img:<attachment id>` or `grad:<name>` (see domain/insights.ts). */
  coverKey?: string | null
  /** Position in the custom order (Sort: Custom); smaller comes first. */
  manualOrder?: number
}

export interface Tag {
  id: string
  name: string
  parentId: string | null
  colorHex: number
  createdAt: number
}

export interface NoteVersion {
  id: string
  noteId: string
  titleSnapshot: string
  bodySnapshot: string
  checklistJsonSnapshot: string
  changeLabel: string
  savedAt: number
}

export interface NoteTemplate {
  id: string
  name: string
  description: string
  category: string
  defaultTitle: string
  defaultBody: string
  defaultNoteType: NoteType
  defaultChecklistJson: string
  defaultColorKey: string
  isBuiltIn: boolean
}

export interface Tombstone {
  id: string
  deletedAt: number
}

export const MAX_VERSIONS_PER_NOTE = 50
export const DEFAULT_TAG_COLOR = 0xff3e6b5c

export function uuid(): string {
  return crypto.randomUUID()
}

export function newNote(partial: Partial<Note> = {}): Note {
  const now = Date.now()
  return {
    id: uuid(),
    title: '',
    body: '',
    noteType: 'TEXT',
    colorKey: 'DEFAULT',
    isPinned: false,
    isArchived: false,
    isTrashed: false,
    isLocked: false,
    reminderTimeMillis: null,
    locationName: null,
    locationAddress: null,
    locationLat: null,
    locationLng: null,
    locationRadiusMeters: 150,
    isGeofenceActive: false,
    sourceFingerprint: null,
    recurrenceRule: null,
    nextResetAt: null,
    lastResetAt: null,
    createdAt: now,
    updatedAt: now,
    lastOpenedAt: 0,
    sensitiveKey: null,
    sourceUrl: null,
    sourceLabel: null,
    whenDone: null,
    expiresAt: null,
    doneAt: null,
    destructAt: null,
    pinnedInTags: [],
    lastEditedBy: null,
    conflict: null,
    trashedAt: null,
    checklist: [],
    tagIds: [],
    attachments: [],
    ...partial,
  }
}

export function newChecklistItem(text = '', partial: Partial<ChecklistItem> = {}): ChecklistItem {
  return { id: uuid(), text, isChecked: false, sortOrder: 0, indentLevel: 0, ...partial }
}

export function sortedChecklist(note: Note): ChecklistItem[] {
  return [...note.checklist].sort((a, b) => a.sortOrder - b.sortOrder)
}

export function isPrivate(note: Note): boolean {
  return note.isLocked || note.sensitiveKey != null
}

export function hasLocation(note: Note): boolean {
  return !!note.locationName?.trim() || !!note.locationAddress?.trim() || (note.locationLat != null && note.locationLng != null)
}

export interface NoteColor {
  key: string
  name: string
  lightBg: string
  lightBorder: string
  darkBg: string
  darkBorder: string
}

// Same tints as NoteColorTint in ui/theme/Color.kt.
export const NOTE_COLORS: NoteColor[] = [
  { key: 'DEFAULT', name: 'Paper', lightBg: '#FFFDF9', lightBorder: '#E3DACB', darkBg: '#22201D', darkBorder: '#3E3A33' },
  { key: 'CORAL', name: 'Blush Clay', lightBg: '#FCEAE6', lightBorder: '#ECC6BD', darkBg: '#3D2520', darkBorder: '#5E3B33' },
  { key: 'ORANGE', name: 'Soft Apricot', lightBg: '#FDF0E1', lightBorder: '#ECD2B4', darkBg: '#3B2B1B', darkBorder: '#5C432B' },
  { key: 'YELLOW', name: 'Buttercream', lightBg: '#FBF6DE', lightBorder: '#E8DCA8', darkBg: '#38321B', darkBorder: '#574E2A' },
  { key: 'GREEN', name: 'Sage Mist', lightBg: '#EBF4EE', lightBorder: '#C7DFCF', darkBg: '#1E3328', darkBorder: '#315241' },
  { key: 'TEAL', name: 'Dewdrop', lightBg: '#E8F4F4', lightBorder: '#C2DDDD', darkBg: '#1B3233', darkBorder: '#2E5152' },
  { key: 'BLUE', name: 'Periwinkle', lightBg: '#ECF1FA', lightBorder: '#C9D5EC', darkBg: '#1E293B', darkBorder: '#334460' },
  { key: 'PURPLE', name: 'Lavender', lightBg: '#F3EEFA', lightBorder: '#D8CBEB', darkBg: '#2C233A', darkBorder: '#47395E' },
  { key: 'GRAY', name: 'Warm Sand', lightBg: '#F1EEE8', lightBorder: '#D9D2C5', darkBg: '#2B2926', darkBorder: '#45423D' },
]

export function noteColor(raw: string | null | undefined): NoteColor {
  const k = (raw ?? 'DEFAULT').trim().toUpperCase()
  const mapped =
    k === 'RED' || k === 'PINK' ? 'CORAL'
    : k === 'BROWN' ? 'ORANGE'
    : k === 'CERULEAN' ? 'TEAL'
    : k === 'GREY' ? 'GRAY'
    : k
  return NOTE_COLORS.find((c) => c.key === mapped) ?? NOTE_COLORS[0]
}

export function tagColorCss(colorHex: number): string {
  return '#' + (colorHex >>> 0).toString(16).padStart(8, '0').slice(2)
}

export const TAG_PALETTE: number[] = [0xff3e6b5c, 0xffc2593f, 0xffb5852a, 0xff4a6fa5, 0xff7b5ea7, 0xff8a8275, 0xff2e7d7a, 0xffa6455f]
