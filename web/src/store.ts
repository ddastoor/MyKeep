// App state and every change to it. Components read state with useStore() and call the actions
// below; each action writes IndexedDB first, then publishes the new state.
import { useSyncExternalStore } from 'react'
import * as db from './db'
import { clearAllThreads as clearAllDeepThreads, clearThread as clearDeepThread, resetSeenHistory as resetDeepSeenHistory } from './ai/deepInsights'
import {
  DEFAULT_TAG_COLOR, MAX_VERSIONS_PER_NOTE, isPrivate, newChecklistItem, newNote, sortedChecklist, uuid,
  type Attachment, type ChecklistItem, type Note, type NoteTemplate, type NoteVersion, type Tag, type Tombstone,
} from './model'
import * as vault from './vault'
import * as whenDone from './domain/whenDone'
import { combine } from './domain/mergeSuggestions'
import { deduplicateAttachments, noteContentHash } from './domain/contentHash'
import { BUILT_IN_TEMPLATES } from './domain/templates'
import { toggleItem as toggleWithChildren } from './domain/powerLists'
import { carryOverItems, dailyKey, dailyTitle, findTodaysDaily, previousDaily, type SavedSearch } from './domain/timeSavers'
import { appendAttachmentsToNotePatch, appendChecklistItemsToNotePatch, appendDailyToNotePatch, appendPlaceToNotePatch, appendSectionToNotePatch, appendTextToNotePatch } from './domain/captureAppend'
import { webDeviceName, resolveConflict, parseConflict, type Resolution } from './domain/reliability'
import { replaceInNote, togglePinInTag, type FindOptions } from './domain/editing'
import { encodeRecurrence, mergeNotes, nextResetAfter, parseRecurrence, renameLinks, normalizeTitle, uncheckMarkdownTasks, sortByAisle, type Recurrence } from './domain/notes'

export const NOTE_FONT_SCALE_MIN = 0.8
export const NOTE_FONT_SCALE_MAX = 1.6
export const NOTE_FONT_SCALE_STEP = 0.05
export const NOTE_FONT_WEIGHT_MIN = 400
export const NOTE_FONT_WEIGHT_MAX = 700
export const NOTE_FONT_WEIGHT_STEP = 100

/** Snaps [scale] to the nearest 5% step inside [0.80, 1.60] (matches Android NoteTypographyPrefs). */
export function clampNoteFontScale(scale: unknown): number {
  const n = typeof scale === 'number' && Number.isFinite(scale) ? scale : 1
  const clamped = Math.min(NOTE_FONT_SCALE_MAX, Math.max(NOTE_FONT_SCALE_MIN, n))
  const snapped = Math.round(clamped / NOTE_FONT_SCALE_STEP) * NOTE_FONT_SCALE_STEP
  return Number(Math.min(NOTE_FONT_SCALE_MAX, Math.max(NOTE_FONT_SCALE_MIN, snapped)).toFixed(2))
}

/** Snaps [weight] to the nearest valid step in {400, 500, 600, 700}. */
export function clampNoteFontWeight(weight: unknown): number {
  const n = typeof weight === 'number' && Number.isFinite(weight) ? weight : 400
  const clamped = Math.min(NOTE_FONT_WEIGHT_MAX, Math.max(NOTE_FONT_WEIGHT_MIN, n))
  return Math.round((clamped - NOTE_FONT_WEIGHT_MIN) / NOTE_FONT_WEIGHT_STEP) * NOTE_FONT_WEIGHT_STEP + NOTE_FONT_WEIGHT_MIN
}

export function noteFontScaleLabel(scale: number): string {
  return `${Math.round(clampNoteFontScale(scale) * 100)}%`
}

export function noteFontWeightLabel(weight: number): string {
  switch (clampNoteFontWeight(weight)) {
    case 500: return 'Medium'
    case 600: return 'Semi-bold'
    case 700: return 'Bold'
    default: return 'Normal'
  }
}

export type Theme = 'system' | 'light' | 'dark'
export interface Settings {
  theme: Theme
  layout: 'grid' | 'list'
  moveCheckedToBottom: boolean
  autoArchiveMonths: number
  remindersEnabled: boolean
  /** Lock the vault again after this many minutes in the background; 0 = only on reload. */
  vaultAutoLockMinutes: number
  /** The first-launch sign-in screen was answered (signed in, or "Use without an account"). */
  signInPromptDone: boolean
  /** Searches saved from the filter bar; kept on this device only. */
  savedSearches: SavedSearch[]
  /** The browser underlines misspelt words while typing. */
  spellCheck: boolean
  /** Start each sentence with a capital letter while typing. */
  autoCapitalize: boolean
  /** Cards show only titles (for use in public). */
  hidePreviews: boolean
  /** Weekly JSON backup to a Google Drive folder, keeping the last 8. */
  backupWeekly: boolean
  backupFolder: string
  lastBackupAt: number | null
  lastBackupError: string
  /** The monthly backup health check: when it last ran, and what it found. */
  lastBackupVerifiedAt: number | null
  lastBackupVerifyOk: boolean
  lastBackupVerifyMessage: string
  /** Device-local note text scale (0.80..1.60) and base boldness (400..700). */
  noteFontScale: number
  noteFontWeight: number
}
export const DEFAULT_SETTINGS: Settings = {
  theme: 'system', layout: 'grid', moveCheckedToBottom: true, autoArchiveMonths: 0, remindersEnabled: true, vaultAutoLockMinutes: 5, signInPromptDone: false, savedSearches: [],
  spellCheck: true, autoCapitalize: true, hidePreviews: false, backupWeekly: false, backupFolder: 'MyKeep Backups', lastBackupAt: null, lastBackupError: '', lastBackupVerifiedAt: null, lastBackupVerifyOk: false, lastBackupVerifyMessage: '',
  noteFontScale: 1, noteFontWeight: 400,
}

export type SyncStatus =
  | { kind: 'disconnected' }
  | { kind: 'syncing' }
  | { kind: 'synced'; at: number; uploaded: number; downloaded: number }
  | { kind: 'error'; message: string }
  | { kind: 'setup'; message: string }

export interface Toast { id: number; message: string; action?: { label: string; run: () => void } }

export interface State {
  ready: boolean
  /** Notes as stored: text of locked/sensitive notes is sealed. */
  stored: Note[]
  /** Opened (decrypted) copies of private notes whose key is available, by id. */
  opened: Record<string, Note>
  tags: Tag[]
  templates: NoteTemplate[]
  settings: Settings
  tombstones: Tombstone[]
  vaultMaterial: vault.VaultKeyMaterial | null
  vaultKey: CryptoKey | null
  vaultUnlocked: boolean
  noteKeys: Record<string, CryptoKey>
  sync: SyncStatus
  /** Bumped when attachment files arrive (from sync), so thumbnails retry. */
  blobRevision: number
  account: { email: string | null; lastSyncedAt: number | null }
  toasts: Toast[]
  /** Notes whose reminder is showing as an in-app alert (with snooze buttons). */
  alerts: string[]
  /** Bumped on every local change, so the sync scheduler knows there is something to upload. */
  revision: number
  /** False while the browser has no connection. */
  online: boolean
  /** Signed in before, but Google's sign-in has run out: syncing waits for one click to sign in again. */
  needsSignIn: boolean
}

let state: State = {
  ready: false, stored: [], opened: {}, tags: [], templates: [], settings: DEFAULT_SETTINGS, tombstones: [],
  vaultMaterial: null, vaultKey: null, vaultUnlocked: false, noteKeys: {}, sync: { kind: 'disconnected' }, blobRevision: 0,
  account: { email: null, lastSyncedAt: null }, toasts: [], alerts: [], revision: 0,
  online: typeof navigator === 'undefined' ? true : navigator.onLine !== false, needsSignIn: false,
}
const listeners = new Set<() => void>()

export function getState(): State {
  return state
}
function set(patch: Partial<State>, localChange = false) {
  state = { ...state, ...patch, revision: localChange ? state.revision + 1 : state.revision }
  listeners.forEach((l) => l())
}
export function subscribe(l: () => void) {
  listeners.add(l)
  return () => listeners.delete(l)
}
export function useStore<T>(sel: (s: State) => T): T {
  return useSyncExternalStore(subscribe, () => sel(state))
}

// ---------------- Display ----------------
const masked = (n: Note): Note => ({
  ...n,
  title: '',
  body: '',
  checklist: n.checklist.map((c) => ({ ...c, text: '' })),
  attachments: n.attachments.map((a) => ({ ...a, caption: '', transcript: '' })),
})

/** The note as the UI shows it: opened if its key is available, masked otherwise. */
export function display(n: Note, s: State = state): Note {
  if (!isPrivate(n) && !hasSealedText(n)) return n
  return s.opened[n.id] ?? masked(n)
}
export function isOpen(n: Note, s: State = state): boolean {
  return (!isPrivate(n) && !hasSealedText(n)) || !!s.opened[n.id]
}
export function hasSealedText(n: Note): boolean {
  return vault.isSealed(n.title) || vault.isSealed(n.body) || n.checklist.some((c) => vault.isSealed(c.text)) ||
    n.attachments.some((a) => vault.isSealed(a.caption) || vault.isSealed(a.transcript))
}
let displayCache: { stored: Note[]; opened: Record<string, Note>; out: Note[] } | null = null
export function displayNotes(s: State = state): Note[] {
  if (displayCache && displayCache.stored === s.stored && displayCache.opened === s.opened) return displayCache.out
  const out = s.stored.map((n) => display(n, s))
  displayCache = { stored: s.stored, opened: s.opened, out }
  return out
}
export function useNotes(): Note[] {
  return useStore((s) => displayNotes(s))
}
export function noteById(id: string): Note | undefined {
  const n = state.stored.find((x) => x.id === id)
  return n && display(n)
}
function keyFor(n: Note, s: State = state): CryptoKey | null {
  return n.sensitiveKey ? s.noteKeys[n.id] ?? null : s.vaultKey
}

async function openNoteText(n: Note, key: CryptoKey | null): Promise<Note | null> {
  const o = async (v: string) => vault.open(v, key)
  const title = await o(n.title)
  const body = await o(n.body)
  if (title == null || body == null) return null
  const checklist: ChecklistItem[] = []
  for (const c of n.checklist) { const t = await o(c.text); if (t == null) return null; checklist.push({ ...c, text: t }) }
  const attachments: Attachment[] = []
  for (const a of n.attachments) attachments.push({ ...a, caption: (await o(a.caption)) ?? '', transcript: (await o(a.transcript)) ?? '' })
  return { ...n, title, body, checklist, attachments }
}

async function sealNoteText(n: Note, key: CryptoKey): Promise<Note> {
  const s = (v: string) => vault.seal(v, key)
  return {
    ...n,
    title: await s(n.title),
    body: await s(n.body),
    checklist: await Promise.all(n.checklist.map(async (c) => ({ ...c, text: await s(c.text) }))),
    attachments: await Promise.all(n.attachments.map(async (a) => ({ ...a, caption: await s(a.caption), transcript: await s(a.transcript) }))),
  }
}

/** Re-opens every private note whose key is available (after an unlock or a sync). */
export async function refreshOpened() {
  const opened: Record<string, Note> = {}
  for (const n of state.stored) {
    if (!isPrivate(n) && !hasSealedText(n)) continue
    const k = keyFor(n)
    if (n.sensitiveKey && !k) continue
    if (n.isLocked && !n.sensitiveKey && !state.vaultUnlocked) continue
    const o = await openNoteText(n, k)
    if (o) opened[n.id] = o
  }
  set({ opened })
}

// ---------------- Loading ----------------
export async function init() {
  const { notes, tags, templates } = await db.getAll()
  if (templates.length === 0) for (const t of BUILT_IN_TEMPLATES) await db.putTemplate(t)
  const rawSettings = { ...DEFAULT_SETTINGS, ...((await db.kvGet<Settings>('settings')) ?? {}) }
  const settings: Settings = {
    ...rawSettings,
    noteFontScale: clampNoteFontScale(rawSettings.noteFontScale),
    noteFontWeight: clampNoteFontWeight(rawSettings.noteFontWeight),
  }
  const tombstones = (await db.kvGet<Tombstone[]>('tombstones')) ?? []
  const vaultMaterial = (await db.kvGet<vault.VaultKeyMaterial>('vault')) ?? null
  const account = (await db.kvGet<State['account']>('account')) ?? { email: null, lastSyncedAt: null }
  // Fill in fields that older copies of a note may lack.
  const normalized = notes.map((n) => ({ ...newNote({ id: n.id, createdAt: n.createdAt, updatedAt: n.updatedAt }), ...n }))
  set({
    ready: true, stored: normalized, tags, templates: templates.length ? templates : BUILT_IN_TEMPLATES, settings, tombstones, vaultMaterial, account,
  })
  await processRecurringResets()
  await sweepWhenDone()
  // Ticking the last item (here or on another device) finishes a note; countdowns run out over time.
  let pending = false
  subscribe(() => {
    if (pending || sweeping) return
    if (!state.stored.some((n) => (n.destructAt != null && n.destructAt <= Date.now()) || whenDone.isDue(display(n), Date.now()))) return
    pending = true
    queueMicrotask(() => { pending = false; void sweepWhenDone() })
  })
  setInterval(() => void sweepWhenDone(), 60_000)
}

// ---------------- Toasts ----------------
let toastSeq = 0
export function toast(message: string, action?: Toast['action']) {
  const t = { id: ++toastSeq, message, action }
  set({ toasts: [...state.toasts.slice(-2), t] })
  setTimeout(() => dismissToast(t.id), action ? 7000 : 4000)
}
export function showAlert(noteId: string) {
  set({ alerts: [...state.alerts.filter((a) => a !== noteId), noteId].slice(-4) })
}
export function dismissAlert(noteId: string) {
  set({ alerts: state.alerts.filter((a) => a !== noteId) })
}

export function dismissToast(id: number) {
  set({ toasts: state.toasts.filter((t) => t.id !== id) })
}

// ---------------- Notes ----------------
const DEVICE = webDeviceName()
export function deviceName(): string { return DEVICE }

/** Saves notes changed on this device: they are stamped with this device and wait for the next sync. */
async function writeStored(changed: Note[], opened?: Record<string, Note>) {
  const list = changed.map((n) => ({ ...n, lastEditedBy: DEVICE, dirty: true }))
  await db.putNotes(list)
  const byId = new Map(list.map((n) => [n.id, n]))
  const existing = new Set(state.stored.map((n) => n.id))
  const stored = state.stored.map((n) => byId.get(n.id) ?? n).concat(list.filter((n) => !existing.has(n.id)))
  set({ stored, ...(opened ? { opened } : {}) }, true)
}

/** Saves the opened (plain) form of a note, sealing it when it is locked or sensitive. */
export async function saveNote(plain: Note, opts: { recordVersion?: boolean; label?: string; touch?: boolean; clearConflict?: boolean } = {}) {
  const prev = state.stored.find((n) => n.id === plain.id)
  const prevPlain = prev ? display(prev) : undefined
  const note: Note = {
    ...plain,
    // When-done state is managed by setWhenDone and the sweep, never by an editor's older copy.
    ...(prev ? { whenDone: prev.whenDone, expiresAt: prev.expiresAt, doneAt: prev.doneAt, destructAt: prev.destructAt } : {}),
    // So are tag pins and a sync conflict, which an open editor's copy may not have seen yet.
    ...(prev ? { pinnedInTags: prev.pinnedInTags ?? [], conflict: opts.clearConflict ? null : prev.conflict ?? null } : {}),
    checklist: plain.checklist.map((c, i) => ({ ...c, sortOrder: i })),
    updatedAt: opts.touch === false ? plain.updatedAt : Math.max(Date.now(), (prev?.updatedAt ?? 0) + 1),
  }
  let toStore = note
  let opened = state.opened
  if (isPrivate(note)) {
    const key = keyFor(note)
    if (!key) throw new Error('This note is locked. Unlock it first.')
    toStore = await sealNoteText(note, key)
    opened = { ...state.opened, [note.id]: note }
  } else if (state.opened[note.id]) {
    opened = { ...state.opened }
    delete opened[note.id]
  }
  if (opts.recordVersion && prevPlain && contentChanged(prevPlain, note)) await recordVersion(note, opts.label ?? 'Edited in EDIT mode')
  else if (opts.recordVersion && !prevPlain) await recordVersion(note, opts.label ?? 'Created')
  // Keep [[links]] pointing at a renamed note.
  if (prevPlain && prevPlain.title.trim() && note.title.trim() && normalizeTitle(prevPlain.title) !== normalizeTitle(note.title) && !isPrivate(note)) {
    await updateLinksAfterRename(note.id, prevPlain.title, note.title)
  }
  await writeStored([toStore], opened)
  return note
}

function contentChanged(a: Note, b: Note) {
  const cl = (n: Note) => JSON.stringify(sortedChecklist(n).map((c) => [c.text, c.isChecked, c.indentLevel]))
  return a.title !== b.title || a.body !== b.body || cl(a) !== cl(b)
}

/** Saves the note as it is now in its history, e.g. "Before AI", so the change after it can be rolled back. */
export async function snapshotVersion(note: Note, label: string) {
  await recordVersion(note, label)
}

async function recordVersion(note: Note, label: string) {
  const existing = await db.versionsFor(note.id)
  const savedAt = Math.max(Date.now(), (existing[0]?.savedAt ?? 0) + 1)
  const key = isPrivate(note) ? keyFor(note) : null
  const s = async (v: string) => (key ? vault.seal(v, key) : v)
  const checklistJson = JSON.stringify(sortedChecklist(note).map((c) => ({ text: c.text, isChecked: c.isChecked, indentLevel: c.indentLevel })))
  await db.putVersion({
    id: uuid(), noteId: note.id, titleSnapshot: await s(note.title), bodySnapshot: await s(note.body),
    checklistJsonSnapshot: await s(checklistJson), changeLabel: label, savedAt,
  })
  for (const old of existing.slice(MAX_VERSIONS_PER_NOTE - 1)) await db.deleteVersion(old.id)
}

export async function versionsFor(noteId: string): Promise<NoteVersion[]> {
  const n = state.stored.find((x) => x.id === noteId)
  const list = await db.versionsFor(noteId)
  if (!n || !isPrivate(n)) return list
  const key = keyFor(n)
  return Promise.all(list.map(async (v) => ({
    ...v,
    titleSnapshot: (await vault.open(v.titleSnapshot, key)) ?? '',
    bodySnapshot: (await vault.open(v.bodySnapshot, key)) ?? '',
    checklistJsonSnapshot: (await vault.open(v.checklistJsonSnapshot, key)) ?? '[]',
  })))
}

export async function restoreVersion(noteId: string, v: NoteVersion) {
  const n = noteById(noteId)
  if (!n) return
  let items: { text: string; isChecked: boolean; indentLevel?: number }[] = []
  try { items = JSON.parse(v.checklistJsonSnapshot) } catch { /* keep empty */ }
  await saveNote({
    ...n, title: v.titleSnapshot, body: v.bodySnapshot,
    checklist: items.map((it, i) => newChecklistItem(it.text, { isChecked: it.isChecked, indentLevel: it.indentLevel ?? 0, sortOrder: i })),
  }, { recordVersion: true, label: `Restored version from ${new Date(v.savedAt).toLocaleString()}` })
  toast('Version restored')
}

async function updateLinksAfterRename(noteId: string, oldTitle: string, newTitle: string) {
  const changed: Note[] = []
  for (const s of state.stored) {
    if (s.id === noteId || isPrivate(s) || !s.body.includes('[[') && !s.checklist.some((c) => c.text.includes('[['))) continue
    const body = renameLinks(s.body, oldTitle, newTitle)
    const checklist = s.checklist.map((c) => ({ ...c, text: renameLinks(c.text, oldTitle, newTitle) }))
    if (body !== s.body || checklist.some((c, i) => c.text !== s.checklist[i].text)) changed.push({ ...s, body, checklist, updatedAt: Date.now() })
  }
  if (changed.length) await writeStored(changed)
}

export async function createNote(partial: Partial<Note> = {}, label = 'Created'): Promise<Note> {
  const n = newNote(partial)
  if (n.isLocked && !state.vaultUnlocked) n.isLocked = false
  await saveNote(n, { recordVersion: !!(n.title || n.body || n.checklist.length), label })
  return n
}

/**
 * Neatly appends text, checklist items, attachments, and/or place info to an existing non-private
 * note, recording a Version History snapshot and triggering automatic Google Drive sync.
 */
export async function appendToNote(
  noteId: string,
  payload: {
    text?: string
    checklistItems?: string[]
    attachments?: Attachment[]
    place?: { name: string; address: string; lat?: number | null; lng?: number | null }
    label?: string
  },
): Promise<Note | null> {
  const existing = noteById(noteId)
  if (!existing || existing.isTrashed || isPrivate(existing)) return null
  let next: Note = existing
  let changed = false
  if (payload.attachments?.length) {
    const p = appendAttachmentsToNotePatch(next, payload.attachments)
    if (p) { next = { ...next, ...p }; changed = true }
  }
  if (payload.text?.trim()) {
    const p = appendTextToNotePatch(next, payload.text)
    if (p) { next = { ...next, ...p }; changed = true }
  }
  if (payload.checklistItems?.length) {
    const p = appendChecklistItemsToNotePatch(next, payload.checklistItems)
    if (p) { next = { ...next, ...p }; changed = true }
  }
  if (payload.place) {
    const p = appendPlaceToNotePatch(next, payload.place.name, payload.place.address, payload.place.lat ?? null, payload.place.lng ?? null)
    if (p) { next = { ...next, ...p }; changed = true }
  }
  if (!changed) return existing
  await saveNote(next, { recordVersion: true, label: payload.label ?? 'Appended from capture bar' })
  return noteById(noteId) ?? next
}

/** Sets (or clears, with null) the same reminder on several notes. */
export async function setReminders(ids: string[], at: number | null) {
  await setFlags(ids, { reminderTimeMillis: at })
  const n = ids.length
  toast(at == null ? (n === 1 ? 'Reminder removed' : `Reminders removed from ${n} notes`) : (n === 1 ? 'Reminder set' : `Reminder set on ${n} notes`))
}

/** Moves a note's reminder to a later time. */
export async function snoozeReminder(id: string, at: number, label: string) {
  dismissAlert(id)
  await setFlags([id], { reminderTimeMillis: at })
  toast(`Snoozed: ${label.toLowerCase()}`)
}

/**
 * Opens today's daily note, creating it when needed: a checklist titled with the date that
 * starts with the unticked items of the latest earlier daily note.
 */
export async function openOrCreateDailyNote(now = Date.now()): Promise<{ note: Note; created: boolean; carried: number }> {
  const all = displayNotes()
  const today = findTodaysDaily(all, now)
  if (today) return { note: today, created: false, carried: 0 }
  const checklist = carryOverItems(previousDaily(all, now))
  const note = await createNote({
    title: dailyTitle(now), noteType: 'CHECKLIST', sourceFingerprint: dailyKey(now),
    checklist: checklist.length ? checklist : [newChecklistItem('', { sortOrder: 0 })],
  }, 'Daily note')
  return { note, created: true, carried: checklist.length }
}

/** Appends today's daily note heading + items neatly onto an existing note (with Version History + Drive sync). */
export async function appendDailyToNote(noteId: string, now = Date.now()): Promise<Note | null> {
  const existing = noteById(noteId)
  if (!existing || existing.isTrashed || isPrivate(existing)) return null
  const patch = appendDailyToNotePatch(existing, displayNotes(), now)
  const next: Note = { ...existing, ...patch }
  await saveNote(next, { recordVersion: true, label: "Appended today's daily note" })
  return noteById(noteId) ?? next
}

/** Appends a headed section (e.g. Today's agenda or Today's journal) neatly onto an existing note. */
export async function appendSectionToNote(
  noteId: string,
  heading: string,
  bodyText: string,
  label: string,
): Promise<Note | null> {
  const existing = noteById(noteId)
  if (!existing || existing.isTrashed || isPrivate(existing)) return null
  const patch = appendSectionToNotePatch(existing, heading, bodyText)
  if (!patch) return existing
  const next: Note = { ...existing, ...patch }
  await saveNote(next, { recordVersion: true, label })
  return noteById(noteId) ?? next
}

export async function markOpened(id: string) {
  const s = state.stored.find((n) => n.id === id)
  if (!s) return
  const updated = { ...s, lastOpenedAt: Date.now() }
  await db.putNote(updated)
  set({ stored: state.stored.map((n) => (n.id === id ? updated : n)) })
}

/** Changes flags without touching the (possibly sealed) text. */
export async function setFlags(ids: string[], flags: Partial<Pick<Note, 'isPinned' | 'isArchived' | 'isTrashed' | 'colorKey' | 'reminderTimeMillis'>>) {
  const now = Date.now()
  const list = state.stored.filter((n) => ids.includes(n.id)).map((n) => ({
    ...n, ...flags,
    ...(flags.isTrashed === true ? { trashedAt: now, isPinned: false } : flags.isTrashed === false ? { trashedAt: null } : {}),
    ...(flags.isArchived === true ? { isPinned: false } : {}),
    updatedAt: Math.max(now, n.updatedAt + 1),
  }))
  await writeStored(list)
}

export async function trashNotes(ids: string[]) {
  const before = state.stored.filter((n) => ids.includes(n.id)).map((n) => ({ id: n.id, isPinned: n.isPinned }))
  await setFlags(ids, { isTrashed: true })
  toast(ids.length === 1 ? 'Note moved to Trash' : `${ids.length} notes moved to Trash`, {
    label: 'Undo',
    run: async () => {
      await setFlags(ids, { isTrashed: false })
      for (const b of before) if (b.isPinned) await setFlags([b.id], { isPinned: true })
    },
  })
}

export async function archiveNotes(ids: string[], archive = true) {
  await setFlags(ids, { isArchived: archive })
  toast(archive ? (ids.length === 1 ? 'Note archived' : `${ids.length} notes archived`) : 'Note unarchived', {
    label: 'Undo', run: () => setFlags(ids, { isArchived: !archive }),
  })
}

export async function deleteForever(ids: string[]) {
  const now = Date.now()
  for (const id of ids) {
    const n = state.stored.find((x) => x.id === id)
    if (n) await db.deleteNote(id, n.attachments.map((a) => a.id))
    clearDeepThread(id)
    resetDeepSeenHistory(id)
  }
  const tombstones = [...state.tombstones.filter((t) => !ids.includes(t.id)), ...ids.map((id) => ({ id, deletedAt: now }))]
  await db.kvSet('tombstones', tombstones)
  const opened = { ...state.opened }
  ids.forEach((id) => delete opened[id])
  set({ stored: state.stored.filter((n) => !ids.includes(n.id)), opened, tombstones }, true)
}

export async function emptyTrash() {
  await deleteForever(state.stored.filter((n) => n.isTrashed).map((n) => n.id))
  toast('Trash emptied')
}

/** Notes stay in Trash for 7 days, like Google Keep. */
// Trash is emptied by power.ts (runTrashAutoEmpty): after 30 days by default, with a heads-up first.

export async function duplicateNote(id: string): Promise<Note | null> {
  const src = state.stored.find((n) => n.id === id)
  if (!src) return null
  if (src.sensitiveKey) { toast("A sensitive note can't be copied"); return null }
  const o = display(src)
  if (src.isLocked && !state.opened[id]) { toast('Unlock the vault to copy this note'); return null }
  const copy = newNote({
    ...o, id: uuid(), title: o.title.trim() ? `${o.title} (Copy)` : 'Copy', isPinned: false, createdAt: Date.now(), lastOpenedAt: 0,
    checklist: o.checklist.map((c) => ({ ...c, id: uuid() })),
    attachments: [],
  })
  for (const a of o.attachments) {
    const nid = uuid()
    const blob = await db.getBlob(a.id)
    if (blob) await db.putBlob(nid, blob)
    copy.attachments.push({ ...a, id: nid })
  }
  await saveNote(copy, { recordVersion: true, label: 'Copied' })
  toast('Copy created')
  return copy
}

// ---------------- Attachments ----------------
export async function addAttachment(noteId: string, blob: Blob | null, meta: Partial<Attachment> & Pick<Attachment, 'type'>): Promise<Attachment> {
  const att: Attachment = {
    id: uuid(), caption: '', mimeType: blob?.type || '', durationMs: 0, createdAt: Date.now(), transcript: '', ...meta,
  }
  if (blob) await db.putBlob(att.id, blob)
  const n = noteById(noteId)
  if (!n) throw new Error('Note not found')
  await saveNote({ ...n, attachments: [...n.attachments, att] })
  return att
}

export async function updateAttachment(noteId: string, attId: string, patch: Partial<Attachment>) {
  const n = noteById(noteId)
  if (!n) return
  await saveNote({ ...n, attachments: n.attachments.map((a) => (a.id === attId ? { ...a, ...patch } : a)) })
}

export async function removeAttachment(noteId: string, attId: string) {
  const n = noteById(noteId)
  if (!n) return
  const removed = n.attachments.find((a) => a.id === attId)
  const blob = await db.getBlob(attId)
  await saveNote({ ...n, attachments: n.attachments.filter((a) => a.id !== attId) })
  await db.deleteBlob(attId)
  toast('Attachment removed', removed ? {
    label: 'Undo',
    run: async () => {
      if (blob) await db.putBlob(removed.id, blob)
      const cur = noteById(noteId)
      if (cur) await saveNote({ ...cur, attachments: [...cur.attachments, removed] })
    },
  } : undefined)
}

const blobUrls = new Map<string, string>()
export async function attachmentUrl(attId: string, fallbackMime?: string): Promise<string | null> {
  const mime = fallbackMime?.split(';')[0].trim().toLowerCase() || ''
  const key = mime ? `${attId}|${mime}` : attId
  if (blobUrls.has(key)) return blobUrls.get(key)!
  const b = await db.getBlob(attId)
  if (!b) return null
  const needsMime = !!mime && (!b.type || b.type === 'application/octet-stream')
  const typed = needsMime ? new Blob([b], { type: mime }) : b
  const url = URL.createObjectURL(typed)
  blobUrls.set(key, url)
  return url
}
export function forgetAttachmentUrl(attId: string) {
  for (const [k, u] of blobUrls.entries()) {
    if (k === attId || k.startsWith(`${attId}|`)) {
      URL.revokeObjectURL(u)
      blobUrls.delete(k)
    }
  }
}

// ---------------- Checklists ----------------
export async function toggleChecklistItem(noteId: string, itemId: string) {
  const n = noteById(noteId)
  if (!n) return
  // Sub-checklists: ticking a parent ticks its children; the last child ticks its parent.
  let items = toggleWithChildren(n.checklist, itemId)
  if (state.settings.moveCheckedToBottom && !items.some((c) => c.indentLevel > 0)) items = [...items.filter((c) => !c.isChecked), ...items.filter((c) => c.isChecked)]
  await saveNote({ ...n, checklist: items })
}
export async function uncheckAll(noteId: string) {
  const n = noteById(noteId)
  if (!n) return
  const before = n.checklist
  await saveNote({ ...n, checklist: sortedChecklist(n).map((c) => ({ ...c, isChecked: false })), body: uncheckMarkdownTasks(n.body) })
  toast('All items unchecked', { label: 'Undo', run: async () => { const c = noteById(noteId); if (c) await saveNote({ ...c, checklist: before }) } })
}
export async function clearChecked(noteId: string) {
  const n = noteById(noteId)
  if (!n) return
  const before = n.checklist
  await saveNote({ ...n, checklist: sortedChecklist(n).filter((c) => !c.isChecked) }, { recordVersion: true, label: 'Cleared checked items' })
  toast('Checked items cleared', { label: 'Undo', run: async () => { const c = noteById(noteId); if (c) await saveNote({ ...c, checklist: before }) } })
}
export async function sortCheckedToBottom(noteId: string) {
  const n = noteById(noteId)
  if (!n) return
  const items = sortedChecklist(n)
  await saveNote({ ...n, checklist: [...items.filter((c) => !c.isChecked), ...items.filter((c) => c.isChecked)] })
}
export async function sortChecklistByAisle(noteId: string) {
  const n = noteById(noteId)
  if (!n) return
  await saveNote({ ...n, checklist: sortByAisle(sortedChecklist(n)) })
  toast('Sorted by aisle')
}

// ---------------- Recurrence ----------------
export async function setRecurrence(noteId: string, r: Recurrence | null) {
  const n = noteById(noteId)
  if (!n) return
  await saveNote({ ...n, recurrenceRule: r ? encodeRecurrence(r) : null, nextResetAt: r ? nextResetAfter(r, Date.now()) : null })
}
export async function resetRecurringNow(noteId: string) {
  const n = noteById(noteId)
  if (!n) return
  const r = parseRecurrence(n.recurrenceRule)
  const now = Date.now()
  await saveNote({
    ...n, checklist: n.checklist.map((c) => ({ ...c, isChecked: false })), body: uncheckMarkdownTasks(n.body),
    lastResetAt: now, nextResetAt: r ? nextResetAfter(r, now) : null,
  }, { recordVersion: true, label: 'Recurring reset' })
}
export async function processRecurringResets() {
  const now = Date.now()
  for (const s of state.stored) {
    if (!s.recurrenceRule || s.nextResetAt == null || s.nextResetAt > now || s.isTrashed) continue
    if (isPrivate(s) && !state.opened[s.id]) continue
    await resetRecurringNow(s.id)
  }
}

// ---------------- When done: keep, archive or self-destruct ----------------
/** Changes fields that aren't sealed (flags, dates) on stored and opened copies alike. */
async function patchNotes(ids: string[], patch: (n: Note) => Partial<Note>) {
  const now = Date.now()
  const list = state.stored.filter((n) => ids.includes(n.id)).map((n) => ({ ...n, ...patch(n), updatedAt: Math.max(now, n.updatedAt + 1) }))
  if (!list.length) return
  const opened = { ...state.opened }
  for (const n of list) if (opened[n.id]) opened[n.id] = { ...opened[n.id], ...patch(opened[n.id]), updatedAt: n.updatedAt }
  await writeStored(list, opened)
}

function whenDoneName(n: Note): string {
  const d = display(n)
  return isPrivate(n) ? 'A protected note' : `“${d.title.trim() || 'Untitled note'}”`
}

/** Sets what happens when the note is done, and optionally a date after which it counts as done. */
export async function setWhenDone(id: string, choice: whenDone.Choice, expiresAt: number | null) {
  await patchNotes([id], () => ({
    whenDone: whenDone.storedValue(choice), expiresAt: choice === 'KEEP' ? null : expiresAt, doneAt: null, destructAt: null,
  }))
  const n = state.stored.find((x) => x.id === id)
  toast(choice === 'KEEP' ? 'When done: keep the note' : n ? whenDone.summary(n) ?? '' : '')
  await sweepWhenDone()
}

async function applyWhenDone(n: Note, now: number) {
  const name = whenDoneName(n)
  const d = whenDone.decide(n, now)
  if (d.kind === 'archive') {
    await patchNotes([n.id], () => ({ doneAt: now, isArchived: true, isPinned: false }))
    toast(`${name} is done and archived`, { label: 'Undo', run: () => setFlags([n.id], { isArchived: false }) })
  } else if (d.kind === 'countdown') {
    await patchNotes([n.id], () => ({ doneAt: now, destructAt: d.destructAt }))
    toast(`${name} is done. It self-destructs in 24 h`, { label: 'Keep', run: () => keepNote(n.id) })
  } else if (d.kind === 'ask') {
    await patchNotes([n.id], () => ({ doneAt: now, destructAt: null }))
    toast(`${name} is done. Move it to Trash?`, { label: 'Move to Trash', run: () => setFlags([n.id], { isTrashed: true, destructAt: null } as Partial<Note>) })
  } else {
    await patchNotes([n.id], () => ({ doneAt: now }))
    toast('Marked done')
  }
}

/** Mark done: the note is done now, whatever its checklist says. */
export async function markDone(id: string) {
  const n = state.stored.find((x) => x.id === id)
  if (!n || n.isTrashed || n.doneAt != null) return
  await applyWhenDone(n, Date.now())
}

/** Puts a note's when-done state back as in [before] (used by the assistant's Undo). */
export async function restoreWhenDone(before: Note) {
  const cur = state.stored.find((x) => x.id === before.id)
  if (!cur) return
  const f = { whenDone: before.whenDone ?? null, expiresAt: before.expiresAt ?? null, doneAt: before.doneAt ?? null, destructAt: before.destructAt ?? null }
  if (cur.whenDone === f.whenDone && cur.expiresAt === f.expiresAt && cur.doneAt === f.doneAt && cur.destructAt === f.destructAt) return
  await patchNotes([before.id], () => f)
}

/** Cancels a countdown; the when-done action is turned off so it doesn't start again. */
export async function keepNote(id: string) {
  await patchNotes([id], () => ({ whenDone: null, destructAt: null }))
  toast("Kept. It won't self-destruct")
}

let sweeping = false
/** Handles every note that became done by itself and every countdown that ran out. */
export async function sweepWhenDone(now = Date.now()) {
  if (sweeping) return
  sweeping = true
  try {
    for (const n of state.stored) {
      if (n.isTrashed) continue
      if (n.destructAt != null && n.destructAt <= now) {
        const name = whenDoneName(n)
        await patchNotes([n.id], () => ({ isTrashed: true, trashedAt: now, isPinned: false, destructAt: null }))
        toast(`${name} self-destructed and is in Trash`, { label: 'Restore', run: () => setFlags([n.id], { isTrashed: false }) })
      } else if (whenDone.isDue(display(n), now)) {
        await applyWhenDone(n, now)
      }
    }
  } finally {
    sweeping = false
  }
}

// ---------------- Merge duplicates ----------------
export async function mergeInto(primaryId: string, otherIds: string[]) {
  const primary = noteById(primaryId)
  const others = otherIds.map(noteById).filter((n): n is Note => !!n)
  if (!primary) return
  const before = { primary, othersTrashed: others.map((o) => o.id) }
  const m = mergeNotes(primary, others)
  // Deduplicate by content hash and copy under new ids so emptying Trash on duplicates never drops kept blobs.
  const copiedAttachments = await copyAttachments(others.flatMap((o) => o.attachments), primary.attachments)
  await saveNote({
    ...primary, title: m.title, body: m.body, tagIds: m.tagIds,
    checklist: m.checklist.map((c, i) => newChecklistItem(c.text, { isChecked: c.isChecked, indentLevel: c.indentLevel, sortOrder: i })),
    attachments: [...primary.attachments, ...copiedAttachments],
  }, { recordVersion: true, label: `Merged ${others.length} duplicate${others.length === 1 ? '' : 's'}` })
  await setFlags(otherIds, { isTrashed: true })
  toast(`Merged ${others.length + 1} notes`, {
    label: 'Undo',
    run: async () => {
      await saveNote(before.primary, { recordVersion: true, label: 'Undid merge' })
      await setFlags(before.othersTrashed, { isTrashed: false })
    },
  })
}

/** Copies attachments and their files under new ids (skipping content duplicates), so originals keep theirs. */
export async function copyAttachments(list: Attachment[], existing: Attachment[] = []): Promise<Attachment[]> {
  const unique = await deduplicateAttachments(existing, list, db.getBlob)
  const out: Attachment[] = []
  for (const a of unique) {
    const copy = { ...a, id: uuid() }
    const blob = await db.getBlob(a.id)
    if (blob) await db.putBlob(copy.id, blob)
    out.push(copy)
  }
  return out
}

/**
 * Smart merge: one new note from [ids] (oldest first, nothing dropped), with copies of their
 * attachments. The originals go to Trash unless [keepOriginals]. Locked and sensitive notes are
 * never merged, since a plain merged note would lose their protection.
 */
export async function mergeIntoNewNote(ids: string[], title: string, keepOriginals: boolean): Promise<Note | null> {
  const notes = [...new Set(ids)].map(noteById).filter((n): n is Note => !!n && !n.isTrashed).sort((a, b) => a.createdAt - b.createdAt)
  if (notes.length < 2 || notes.some((n) => isPrivate(n))) return null
  const c = combine(notes, title)
  const attachments = await copyAttachments(notes.flatMap((n) => n.attachments).sort((x, y) => x.createdAt - y.createdAt))
  const merged = await createNote({
    title: title.trim(), body: c.body, noteType: c.noteType, colorKey: notes[0].colorKey, tagIds: c.tagIds,
    checklist: c.checklist.map((x, i) => newChecklistItem(x.text, { isChecked: x.isChecked, indentLevel: x.indentLevel, sortOrder: i })),
    attachments,
  }, `Merged ${notes.length} notes`)
  const trashed = keepOriginals ? [] : notes.map((n) => n.id)
  if (trashed.length) await setFlags(trashed, { isTrashed: true })
  toast(`Merged ${notes.length} notes into “${merged.title || 'Untitled'}”`, {
    label: 'Undo',
    run: async () => {
      await deleteForever([merged.id])
      if (trashed.length) await setFlags(trashed, { isTrashed: false })
    },
  })
  return merged
}

/**
 * Rejects a newly created note whose content is identical (same SHA-256) to an existing note that
 * isn't in Trash: the new copy is removed and the original is returned.
 */
export async function rejectIfExactDuplicate(newId: string): Promise<Note | null> {
  const fresh = state.stored.find((n) => n.id === newId)
  if (!fresh) return null
  const hash = await noteContentHash(display(fresh), db.getBlob)
  if (!hash) return null
  const others = state.stored.filter((n) => n.id !== newId && !n.isTrashed && isOpen(n)).sort((a, b) => a.createdAt - b.createdAt)
  for (const o of others) {
    if ((await noteContentHash(display(o), db.getBlob)) === hash) {
      // Never synced, so no deletion needs announcing.
      await db.deleteNote(newId, fresh.attachments.map((a) => a.id))
      const opened = { ...state.opened }
      delete opened[newId]
      set({ stored: state.stored.filter((n) => n.id !== newId), opened })
      return display(o)
    }
  }
  return null
}

// ---------------- Tags ----------------
export async function createTag(name: string, parentId: string | null = null, colorHex = DEFAULT_TAG_COLOR): Promise<Tag> {
  const trimmed = name.trim()
  const existing = state.tags.find((t) => t.name.toLowerCase() === trimmed.toLowerCase() && (t.parentId ?? null) === parentId)
  if (existing) return existing
  const tag: Tag = { id: uuid(), name: trimmed, parentId, colorHex, createdAt: Date.now() }
  await db.putTag(tag)
  set({ tags: [...state.tags, tag] }, true)
  return tag
}
/** "Work/Projects/Q4" → nested tags, returning the leaf. */
export async function ensureTagPath(path: string, colorHex = DEFAULT_TAG_COLOR): Promise<Tag | null> {
  const segs = path.split(/\/|::|>|›/).map((s) => s.trim()).filter(Boolean)
  let parent: Tag | null = null
  for (const s of segs) parent = await createTag(s, parent?.id ?? null, colorHex)
  return parent
}
export async function updateTag(id: string, patch: Partial<Pick<Tag, 'name' | 'parentId' | 'colorHex'>>) {
  const t = state.tags.find((x) => x.id === id)
  if (!t) return
  if (patch.parentId && descendantIds(id).has(patch.parentId)) { toast("A tag can't go inside its own sub-tag"); return }
  const nt = { ...t, ...patch, name: (patch.name ?? t.name).trim() }
  await db.putTag(nt)
  set({ tags: state.tags.map((x) => (x.id === id ? nt : x)) }, true)
}
export function descendantIds(rootId: string, tags = state.tags): Set<string> {
  const out = new Set<string>([rootId])
  let grew = true
  while (grew) {
    grew = false
    for (const t of tags) if (t.parentId && out.has(t.parentId) && !out.has(t.id)) { out.add(t.id); grew = true }
  }
  return out
}
/** Deletes a tag; its sub-tags move up to its parent and notes keep their other tags. */
export async function deleteTag(id: string) {
  const t = state.tags.find((x) => x.id === id)
  if (!t) return
  const children = state.tags.filter((x) => x.parentId === id).map((c) => ({ ...c, parentId: t.parentId }))
  for (const c of children) await db.putTag(c)
  await db.deleteTag(id)
  const touched = state.stored.filter((n) => n.tagIds.includes(id)).map((n) => ({ ...n, tagIds: n.tagIds.filter((x) => x !== id), updatedAt: Date.now() }))
  await db.putNotes(touched)
  const byId = new Map(touched.map((n) => [n.id, n]))
  set({
    tags: state.tags.filter((x) => x.id !== id).map((x) => children.find((c) => c.id === x.id) ?? x),
    stored: state.stored.map((n) => byId.get(n.id) ?? n),
  }, true)
}
export async function setNoteTags(ids: string[], tagId: string, attach: boolean) {
  const list = state.stored.filter((n) => ids.includes(n.id)).map((n) => ({
    ...n, tagIds: attach ? [...new Set([...n.tagIds, tagId])] : n.tagIds.filter((t) => t !== tagId), updatedAt: Date.now(),
  }))
  await writeStored(list)
}
export function tagPath(tagId: string, tags = state.tags): string {
  const byId = new Map(tags.map((t) => [t.id, t]))
  const parts: string[] = []
  let cur = byId.get(tagId)
  const seen = new Set<string>()
  while (cur && !seen.has(cur.id)) { seen.add(cur.id); parts.unshift(cur.name); cur = cur.parentId ? byId.get(cur.parentId) : undefined }
  return parts.join(' › ')
}

// ---------------- Templates ----------------
export async function saveTemplate(t: NoteTemplate) {
  await db.putTemplate(t)
  set({ templates: [...state.templates.filter((x) => x.id !== t.id), t] })
}
export async function deleteTemplate(id: string) {
  await db.deleteTemplate(id)
  set({ templates: state.templates.filter((x) => x.id !== id) })
}
export async function createFromTemplate(t: NoteTemplate): Promise<Note> {
  let items: { text: string; isChecked: boolean; indentLevel?: number }[] = []
  try { items = JSON.parse(t.defaultChecklistJson) } catch { /* none */ }
  return createNote({
    title: t.defaultTitle, body: t.defaultBody, noteType: t.defaultNoteType, colorKey: t.defaultColorKey,
    checklist: items.map((it, i) => newChecklistItem(it.text, { isChecked: it.isChecked, indentLevel: it.indentLevel ?? 0, sortOrder: i })),
  }, `From template: ${t.name}`)
}

// ---------------- Settings ----------------
export async function updateSettings(patch: Partial<Settings>) {
  const merged = { ...state.settings, ...patch }
  const settings: Settings = {
    ...merged,
    noteFontScale: clampNoteFontScale(merged.noteFontScale),
    noteFontWeight: clampNoteFontWeight(merged.noteFontWeight),
  }
  await db.kvSet('settings', settings)
  set({ settings })
}

// ---------------- Vault ----------------
export async function setVaultMaterial(material: vault.VaultKeyMaterial | null) {
  if (material) await db.kvSet('vault', material)
  else await db.kvDelete('vault')
  set({ vaultMaterial: material }, true)
}
/** Sets up the vault PIN; reuses the synced vault key when the PIN opens it. */
export async function setupVault(pin: string): Promise<'ok' | 'mismatch'> {
  if (state.vaultMaterial) {
    const key = await vault.openVault(state.vaultMaterial, pin)
    if (!key) return 'mismatch'
    await rewrapVaultIfOld(key, pin)
    set({ vaultKey: key, vaultUnlocked: true })
  } else {
    const { material, key } = await vault.createVault(pin)
    await setVaultMaterial(material)
    set({ vaultKey: key, vaultUnlocked: true })
  }
  await refreshOpened()
  return 'ok'
}
export async function unlockVault(pin: string): Promise<boolean> {
  if (!state.vaultMaterial) return (await setupVault(pin)) === 'ok'
  const key = await vault.openVault(state.vaultMaterial, pin)
  if (!key) return false
  await rewrapVaultIfOld(key, pin)
  set({ vaultKey: key, vaultUnlocked: true })
  await refreshOpened()
  return true
}
/**
 * A vault key still wrapped with PBKDF2 is wrapped again with Argon2id once the PIN opens it (the
 * notes themselves are never re-encrypted). Only this browser's copy changes: Drive sync gives a
 * vault key only to a device that has none, so other devices keep their own wrapped copy.
 */
async function rewrapVaultIfOld(key: CryptoKey, pin: string) {
  const before = state.vaultMaterial
  if (!before || !vault.vaultNeedsRewrap(before)) return
  try {
    const material = await vault.wrapVault(key, pin, before)
    if (state.vaultMaterial === before) await setVaultMaterial(material)
  } catch { /* keep the old copy; it still opens */ }
}
export function lockVault() {
  const opened: Record<string, Note> = {}
  set({ vaultKey: null, vaultUnlocked: false, noteKeys: {}, opened })
}
export async function changeVaultPin(oldPin: string, newPin: string): Promise<boolean> {
  if (!state.vaultMaterial) return false
  const key = await vault.openVault(state.vaultMaterial, oldPin)
  if (!key) return false
  await setVaultMaterial(await vault.wrapVault(key, newPin, state.vaultMaterial))
  set({ vaultKey: key, vaultUnlocked: true })
  return true
}
/**
 * Makes a new recovery kit for the open vault and returns its code (shown once, for printing).
 * Any earlier kit stops working here, and on other devices once they sync.
 */
export async function createRecoveryKit(): Promise<string | null> {
  if (!state.vaultMaterial || !state.vaultKey) return null
  const code = vault.newRecoveryCode()
  await setVaultMaterial({ ...state.vaultMaterial, ...(await vault.wrapRecovery(state.vaultKey, code)) })
  return code
}
/** Opens the vault with the recovery code and sets [newPin]. False when the code is wrong. */
export async function recoverVault(code: string, newPin: string): Promise<boolean> {
  const m = state.vaultMaterial
  if (!m) return false
  const key = await vault.openWithRecovery(m, code)
  if (!key) return false
  await setVaultMaterial(await vault.wrapVault(key, newPin, m))
  set({ vaultKey: key, vaultUnlocked: true })
  await refreshOpened()
  return true
}
/** Moves a note into (or out of) the vault. The vault must be unlocked. */
/** Moves many notes into (or out of) the vault at once. */
export async function setNotesLocked(ids: string[], locked: boolean): Promise<number> {
  if (!state.vaultUnlocked || !state.vaultKey) { toast('Unlock the vault first (Vault screen)'); return 0 }
  let done = 0
  for (const id of ids) {
    const n = noteById(id)
    if (!n || n.sensitiveKey || n.isLocked === locked) continue
    await saveNote({ ...n, isLocked: locked, isPinned: locked ? false : n.isPinned })
    if (locked) { clearDeepThread(id); resetDeepSeenHistory(id) }
    done++
  }
  toast(locked ? `${done} note${done === 1 ? '' : 's'} moved to the vault` : `${done} note${done === 1 ? '' : 's'} removed from the vault`)
  return done
}

export async function setNoteLocked(id: string, locked: boolean) {
  if (!state.vaultUnlocked || !state.vaultKey) { toast('Unlock the vault first'); return false }
  const n = noteById(id)
  if (!n) return false
  await saveNote({ ...n, isLocked: locked, isPinned: locked ? false : n.isPinned })
  if (locked) { clearDeepThread(id); resetDeepSeenHistory(id) }
  toast(locked ? 'Moved to the vault' : 'Removed from the vault')
  return true
}

// ---------------- Sensitive notes ----------------
export async function makeSensitive(id: string, password: string) {
  const n = noteById(id)
  if (!n) return
  if (!isOpen(state.stored.find((x) => x.id === id)!)) { toast('Open the note first'); return }
  const p = await vault.protectNote(password)
  clearDeepThread(id)
  resetDeepSeenHistory(id)
  set({ noteKeys: { ...state.noteKeys, [id]: p.key } })
  await saveNote({ ...n, sensitiveKey: p.stored })
  toast('Note is now sensitive')
}
export async function openSensitiveNote(id: string, password: string): Promise<boolean> {
  const s = state.stored.find((x) => x.id === id)
  if (!s?.sensitiveKey) return false
  const key = await vault.openSensitive(s.sensitiveKey, password)
  if (!key) return false
  const o = await openNoteText(s, key)
  if (!o) return false
  set({ noteKeys: { ...state.noteKeys, [id]: key }, opened: { ...state.opened, [id]: o } })
  await rewrapSensitiveIfOld(id, s.sensitiveKey, key, password)
  return true
}
/**
 * A sensitive note protected before Argon2id gets its key wrapped again (same key, so the text is
 * untouched). updatedAt stays as it is, so this never beats a real edit in a sync merge and the
 * new copy spreads to other devices only with the note's next real edit.
 */
async function rewrapSensitiveIfOld(id: string, before: string, key: CryptoKey, password: string) {
  if (!vault.sensitiveNeedsRewrap(before)) return
  try {
    const sensitiveKey = await vault.wrapSensitive(key, password)
    const current = state.stored.find((x) => x.id === id)
    if (!current || current.sensitiveKey !== before) return
    const updated = { ...current, sensitiveKey }
    await db.putNote(updated)
    set({ stored: state.stored.map((n) => (n.id === id ? updated : n)) })
  } catch { /* keep the old copy; it still opens */ }
}
export function closeSensitiveNote(id: string) {
  const s = state.stored.find((x) => x.id === id)
  if (!s?.sensitiveKey) return
  const noteKeys = { ...state.noteKeys }
  delete noteKeys[id]
  const opened = { ...state.opened }
  delete opened[id]
  set({ noteKeys, opened })
}
export async function removeSensitive(id: string, password: string): Promise<boolean> {
  const s = state.stored.find((x) => x.id === id)
  if (!s?.sensitiveKey) return false
  const key = await vault.openSensitive(s.sensitiveKey, password)
  if (!key) return false
  const o = await openNoteText(s, key)
  if (!o) return false
  set({ noteKeys: { ...state.noteKeys, [id]: key }, opened: { ...state.opened, [id]: o } })
  if (o.isLocked && !state.vaultUnlocked) { toast('Unlock the vault first'); return false }
  await saveNote({ ...o, sensitiveKey: null })
  closeSensitiveNote(id)
  toast('Sensitive protection removed')
  return true
}

// ---------------- Sync plumbing ----------------
export function blobsArrived() {
  set({ blobRevision: state.blobRevision + 1 })
}
export function setSync(sync: SyncStatus) {
  set({ sync })
}
export function setConnection(patch: Partial<Pick<State, 'online' | 'needsSignIn'>>) {
  if (Object.entries(patch).every(([k, v]) => state[k as 'online' | 'needsSignIn'] === v)) return
  set(patch)
}
export async function setAccount(account: State['account']) {
  await db.kvSet('account', account)
  set({ account })
}
export async function applyRemote(upserted: Note[], deleted: string[], newTags: Tag[], tombstones: Tombstone[]) {
  for (const t of newTags) await db.putTag(t)
  await db.putNotes(upserted)
  for (const id of deleted) {
    const n = state.stored.find((x) => x.id === id)
    if (n) await db.deleteNote(id, n.attachments.map((a) => a.id))
  }
  await db.kvSet('tombstones', tombstones)
  const up = new Map(upserted.map((n) => [n.id, n]))
  const existing = new Set(state.stored.map((n) => n.id))
  const stored = state.stored.filter((n) => !deleted.includes(n.id)).map((n) => up.get(n.id) ?? n)
    .concat(upserted.filter((n) => !existing.has(n.id)))
  set({ stored, tags: [...state.tags, ...newTags], tombstones })
  await refreshOpened()
}
export async function replaceAllData(notes: Note[], tags: Tag[]) {
  await db.putNotes(notes)
  for (const t of tags) await db.putTag(t)
  const ids = new Set(notes.map((n) => n.id))
  const tagIds = new Set(tags.map((t) => t.id))
  set({ stored: [...state.stored.filter((n) => !ids.has(n.id)), ...notes], tags: [...state.tags.filter((t) => !tagIds.has(t.id)), ...tags] }, true)
}

export async function signOutAndForget() {
  clearAllDeepThreads()
  await db.clearAll()
  location.reload()
}

// ---------------- Editing, navigation and reliability (features 33–50) ----------------
/** Notes uploaded in a sync (with the time each had then) are clean again unless edited since. */
export async function markSynced(uploaded: Map<string, number>) {
  const list = state.stored.filter((n) => n.dirty && uploaded.get(n.id) === n.updatedAt).map((n) => ({ ...n, dirty: false }))
  if (!list.length) return
  await db.putNotes(list)
  const byId = new Map(list.map((n) => [n.id, n]))
  set({ stored: state.stored.map((n) => byId.get(n.id) ?? n) })
}

/** Replaces text in many notes at once (private notes only while they are open). Returns notes and matches changed. */
export async function replaceAcrossNotes(ids: string[], query: string, replacement: string, opts: FindOptions = {}): Promise<{ notes: number; matches: number }> {
  let notes = 0
  let matches = 0
  const before: Note[] = []
  for (const id of ids) {
    const stored = state.stored.find((n) => n.id === id)
    if (!stored || !isOpen(stored)) continue
    const plain = display(stored)
    const r = replaceInNote(plain, query, replacement, opts)
    if (!r.count) continue
    before.push(plain)
    await saveNote(r.note, { recordVersion: true, label: `Replaced “${query}” with “${replacement}”` })
    notes++
    matches += r.count
  }
  if (notes) {
    toast(`Replaced ${matches} match${matches === 1 ? '' : 'es'} in ${notes} note${notes === 1 ? '' : 's'}`, {
      label: 'Undo', run: async () => { for (const b of before) await saveNote(b, { recordVersion: true, label: 'Undid replace' }) },
    })
  }
  return { notes, matches }
}

/** Pins or unpins a note inside one tag's view (the main Pinned section is separate). */
export async function togglePinnedInTag(id: string, tagId: string) {
  const n = state.stored.find((x) => x.id === id)
  if (!n) return
  const pinnedInTags = togglePinInTag(n, tagId)
  await writeStored([{ ...n, pinnedInTags, updatedAt: Math.max(Date.now(), n.updatedAt + 1) }])
  toast(pinnedInTags.includes(tagId) ? `Pinned in ${tagPath(tagId)}` : `Unpinned from ${tagPath(tagId)}`)
}

/** Settles a sync conflict: keep this copy, take the other, keep both, or merge them. */
export async function resolveNoteConflict(id: string, how: Resolution): Promise<Note | null> {
  const stored = state.stored.find((n) => n.id === id)
  if (!stored) return null
  const other = parseConflict(stored.conflict)
  const current = display(stored)
  if (!other) { await saveNote(current, { clearConflict: true }); return null }
  const r = resolveConflict(current, other, how)
  await saveNote(r.note, { clearConflict: true, recordVersion: how !== 'mine', label: how === 'theirs' ? `Took the version from ${other.device}` : how === 'merge' ? 'Merged both versions' : 'Kept this version' })
  let copy: Note | null = null
  if (r.copy) copy = await createNote(r.copy, `Copy from ${other.device}`)
  toast(how === 'mine' ? 'Kept this version' : how === 'theirs' ? `Using the version from ${other.device}` : how === 'both' ? 'Kept both versions' : 'Merged both versions')
  return copy
}
