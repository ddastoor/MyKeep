// Binds the AI tools to the web app's store.
import * as store from '../store'
import { openOrCreateJournal } from '../insightsStore'
import { hasValidToken, syncNow } from '../sync/drive'
import * as shared from '../sync/sharedLists'
import { exportJsonBundle, exportMarkdownZip } from '../domain/takeout'
import type { NotesPort } from './tools'

const onOff = (b: boolean) => (b ? 'on' : 'off')
const SETTING_KEYS = {
  move_checked_to_bottom: 'moveCheckedToBottom', hide_previews: 'hidePreviews', spell_check: 'spellCheck', auto_capitalize: 'autoCapitalize', weekly_backup: 'backupWeekly',
} as const

export const storePort: NotesPort = {
  notes: () => store.getState().stored,
  tags: () => store.getState().tags,
  tagPath: (id) => store.tagPath(id),
  create: (partial, label) => store.createNote(partial, label),
  save: async (note, label) => { await store.saveNote(note, { recordVersion: true, label }) },
  ensureTag: (path) => store.ensureTagPath(path),
  snapshot: (note, label) => store.snapshotVersion(note, label),
  merge: (primaryId, otherIds) => store.mergeInto(primaryId, otherIds),
  copyAttachments: (attachments) => store.copyAttachments(attachments),
  deleteForever: (ids) => store.deleteForever(ids),
  updateTag: (id, patch) => store.updateTag(id, patch),
  deleteTag: (id) => store.deleteTag(id),
  versions: (noteId) => store.versionsFor(noteId),
  templates: () => store.getState().templates,
  saveTemplate: (t) => store.saveTemplate(t),
  deleteTemplate: (id) => store.deleteTemplate(id),
  togglePinInTag: (noteId, tagId) => store.togglePinnedInTag(noteId, tagId),
  journal: async () => { const r = await openOrCreateJournal(); return { id: r.note.id, created: r.created } },
  setWhenDone: (id, choice, expiresAt) => store.setWhenDone(id, choice, expiresAt),
  markDone: (id) => store.markDone(id),
  restoreWhenDone: (before) => store.restoreWhenDone(before),
  savedSearches: () => store.getState().settings.savedSearches ?? [],
  setSavedSearches: (list) => store.updateSettings({ savedSearches: list }),
  settings: () => {
    const x = store.getState().settings
    return {
      theme: x.theme, layout: x.layout, auto_archive_months: String(x.autoArchiveMonths),
      ...Object.fromEntries(Object.entries(SETTING_KEYS).map(([k, v]) => [k, onOff(!!x[v])])),
    }
  },
  setSetting: async (name, value) => {
    if (name === 'theme') await store.updateSettings({ theme: value as store.Theme })
    else if (name === 'layout') await store.updateSettings({ layout: value as 'grid' | 'list' })
    else if (name === 'auto_archive_months') await store.updateSettings({ autoArchiveMonths: Number(value) })
    else if (name in SETTING_KEYS) await store.updateSettings({ [SETTING_KEYS[name as keyof typeof SETTING_KEYS]]: value === 'on' })
  },
  syncNow: async () => {
    if (!hasValidToken()) return 'Sync needs you to sign in with Google first (Sync screen)'
    await syncNow()
    const st = store.getState().sync
    return st.kind === 'error' ? `Sync failed: ${st.message}` : 'Synced with Google Drive'
  },
  sharedLists: () => shared.sharedLinks().map((l) => ({ noteId: l.noteId, sharedWith: l.sharedWith, isOwner: l.isOwner })),
  stopSharing: async (noteId) => shared.stopSharing(noteId),
  syncShared: async (noteId) => {
    if (!hasValidToken()) return 'Shared lists need you to sign in with Google first (Shared lists screen)'
    try {
      if (noteId) await shared.syncOne(noteId)
      else await shared.syncAll()
      return noteId ? 'Synced the shared list' : 'Synced shared lists'
    } catch (e) { return `Sync failed: ${(e as Error).message}` }
  },
  dailyNote: async () => { const r = await store.openOrCreateDailyNote(); return { id: r.note.id, created: r.created } },
  exportNotes: async (format) => {
    if (format === 'json_backup') {
      exportJsonBundle()
      return 'Downloaded a JSON backup'
    }
    const skipped = await exportMarkdownZip()
    return skipped ? `Downloaded Markdown .zip (${skipped} locked note${skipped === 1 ? '' : 's'} left out)` : 'Downloaded Markdown .zip'
  },
  supportsLockScreen: () => false,
}

/**
 * The store with "Include locked notes" on: locked notes that are unlocked right now (vault PIN,
 * or a note's own password this session) are readable and changeable; the rest stay hidden.
 * Changes to them are sealed again as they are saved.
 */
export const storePortWithLocked: NotesPort = {
  ...storePort,
  notes: () => store.displayNotes(),
  canUsePrivate: (note) => store.isOpen(note),
}
