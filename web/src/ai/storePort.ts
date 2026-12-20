// Binds the AI tools to the web app's store.
import * as store from '../store'
import { openOrCreateJournal } from '../insightsStore'
import type { NotesPort } from './tools'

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
  dailyNote: async () => { const r = await store.openOrCreateDailyNote(); return { id: r.note.id, created: r.created } },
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
