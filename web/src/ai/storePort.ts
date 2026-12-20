// Binds the AI tools to the web app's store.
import * as store from '../store'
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
}
