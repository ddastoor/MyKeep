// Live shared checklists, like Android's SharedChecklistSync: a checklist note kept in step with a
// JSON file in the owner's Google Drive that several people can edit. Which notes are linked to
// which file travels in the Drive sync bundle, so the phone and the web app use the same file.
import { useSyncExternalStore } from 'react'
import * as db from '../db'
import * as store from '../store'
import { isPrivate, sortedChecklist, uuid, type ChecklistItem, type Note } from '../model'
import { FORMAT, mergeItems, mergeText, parseDriveFileId, sameItems, type SharedListDocument, type SharedListItem } from '../domain/sharedList'
import { authorize, googleApi, hasScopes, hasValidToken } from './drive'
import { DRIVE_FILE_SCOPE } from './googleDocs'
import { TOMBSTONE_TTL_MS, type DriveSharedListDto, type DriveSyncBundle } from './bundle'

/** Opening a list someone else made needs full Drive access: drive.file only sees MyKeep's own files. */
export const DRIVE_SCOPE = 'https://www.googleapis.com/auth/drive'
export const scopesFor = (isOwner: boolean) => (isOwner ? [DRIVE_FILE_SCOPE] : [DRIVE_FILE_SCOPE, DRIVE_SCOPE])

export interface SharedLink {
  noteId: string
  fileId: string
  isOwner: boolean
  sharedWith: string
  baseItems: SharedListItem[]
  baseTitle: string
  lastSyncedAt: number
}
interface State { links: Record<string, SharedLink>; stopped: Record<string, number>; errors: Record<string, string> }
let state: State = { links: {}, stopped: {}, errors: {} }
const listeners = new Set<() => void>()
function set(patch: Partial<State>, persist = true) {
  state = { ...state, ...patch }
  listeners.forEach((l) => l())
  if (persist) { void db.kvSet('sharedLists', state.links); void db.kvSet('stoppedSharedLists', state.stopped) }
}
export const getSharedState = () => state
/** Every live shared list on this device. */
export function sharedLinks(): SharedLink[] { return Object.values(state.links) }

export function useSharedLists(): State {
  return useSyncExternalStore((l) => { listeners.add(l); return () => listeners.delete(l) }, () => state)
}

export async function loadSharedLists() {
  state = {
    links: (await db.kvGet<Record<string, SharedLink>>('sharedLists')) ?? {},
    stopped: (await db.kvGet<Record<string, number>>('stoppedSharedLists')) ?? {},
    errors: {},
  }
  listeners.forEach((l) => l())
}

const itemsOf = (n: Note): SharedListItem[] => sortedChecklist(n).map((c) => ({ id: c.id, text: c.text, isChecked: c.isChecked, indentLevel: c.indentLevel }))
const toChecklist = (items: SharedListItem[]): ChecklistItem[] => items.map((x, i) => ({ id: x.id, text: x.text, isChecked: x.isChecked, indentLevel: x.indentLevel, sortOrder: i }))
const fileName = (title: string) => `${title.trim() || 'Shared list'} (MyKeep list).json`

// ---------------- Drive sync bundle ----------------
export function bundleFields(now = Date.now()): Pick<DriveSyncBundle, 'sharedLists' | 'stoppedSharedLists'> {
  return {
    sharedLists: Object.values(state.links).map((l) => ({ noteId: l.noteId, fileId: l.fileId, isOwner: l.isOwner, sharedWith: l.sharedWith })),
    stoppedSharedLists: Object.entries(state.stopped).filter(([, at]) => now - at <= TOMBSTONE_TTL_MS).map(([id, deletedAt]) => ({ id, deletedAt })),
  }
}

/** Adopts the links another device made, and drops the ones it stopped (same rules as Android). */
export function mergeFromBundle(remote: DriveSyncBundle, now = Date.now()) {
  const stopped: Record<string, number> = {}
  for (const [id, at] of [...Object.entries(state.stopped), ...(remote.stoppedSharedLists ?? []).map((t) => [t.id, t.deletedAt] as const)]) {
    if (now - at <= TOMBSTONE_TTL_MS) stopped[id] = Math.max(stopped[id] ?? 0, at)
  }
  const links = Object.fromEntries(Object.entries(state.links).filter(([, l]) => !(l.fileId in stopped)))
  const byFile = new Set(Object.values(links).map((l) => l.fileId))
  for (const r of (remote.sharedLists ?? []) as DriveSharedListDto[]) {
    if (r.fileId in stopped) continue
    const local = links[r.noteId]
    if (!local) {
      const n = store.noteById(r.noteId)
      if (!n || isPrivate(n) || byFile.has(r.fileId)) continue
      links[r.noteId] = { noteId: r.noteId, fileId: r.fileId, isOwner: r.isOwner, sharedWith: r.sharedWith ?? '', baseItems: itemsOf(n), baseTitle: n.title, lastSyncedAt: 0 }
      byFile.add(r.fileId)
    } else if (local.fileId === r.fileId && r.sharedWith?.trim()) {
      const people = [...new Set([...local.sharedWith.split(','), ...r.sharedWith.split(',')].map((x) => x.trim()).filter(Boolean))].join(', ')
      if (people !== local.sharedWith) links[r.noteId] = { ...local, sharedWith: people }
    }
  }
  set({ links, stopped })
}

// ---------------- Drive calls ----------------
const API = 'https://www.googleapis.com'

async function download(fileId: string): Promise<SharedListDocument> {
  let doc: SharedListDocument
  try {
    doc = await googleApi<SharedListDocument>(`${API}/drive/v3/files/${encodeURIComponent(fileId)}?alt=media`, {}, 'Google Drive')
  } catch (e) {
    const m = e instanceof Error ? e.message : ''
    if (m.endsWith('404')) throw new Error('The shared list is gone, or this account can\'t open it.')
    if (m.endsWith('403')) throw new Error('This Google account doesn\'t have access to that list.')
    throw e
  }
  if (!doc || doc.format !== FORMAT) throw new Error('That file isn\'t a MyKeep shared list.')
  return { ...doc, items: (doc.items ?? []).map((x) => ({ id: x.id, text: x.text ?? '', isChecked: !!x.isChecked, indentLevel: x.indentLevel ?? 0 })) }
}

async function upload(fileId: string, doc: SharedListDocument) {
  await googleApi(`${API}/upload/drive/v3/files/${encodeURIComponent(fileId)}?uploadType=media`, {
    method: 'PATCH', body: JSON.stringify(doc), headers: { 'Content-Type': 'application/json; charset=utf-8' },
  }, 'Google Drive')
}

const documentFor = (n: Note): SharedListDocument => ({ format: FORMAT, version: 1, title: n.title, updatedAt: Date.now(), items: itemsOf(n) })

/** Turns a checklist note into a live list and invites [emails] as editors. Call from a click. */
export async function startSharing(noteId: string, emails: string[]): Promise<{ fileId: string; failed: string[] }> {
  await authorize(scopesFor(true))
  const n = store.noteById(noteId)
  if (!n) throw new Error('Note not found')
  if (isPrivate(n)) throw new Error("Vault and sensitive notes can't be shared")
  let link = state.links[noteId]
  if (!link) {
    const doc = documentFor(n)
    const boundary = `mykeep${Math.random().toString(36).slice(2)}`
    const body = new Blob([
      `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify({ name: fileName(n.title), mimeType: 'application/json', description: 'Live shared list from MyKeep' })}\r\n`,
      `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(doc)}\r\n--${boundary}--`,
    ])
    const created = await googleApi<{ id: string }>(`${API}/upload/drive/v3/files?uploadType=multipart&fields=id`, {
      method: 'POST', body, headers: { 'Content-Type': `multipart/related; boundary=${boundary}` },
    }, 'Google Drive')
    link = { noteId, fileId: created.id, isOwner: true, sharedWith: '', baseItems: doc.items, baseTitle: doc.title, lastSyncedAt: Date.now() }
    set({ links: { ...state.links, [noteId]: link } })
  }
  const cleaned = [...new Set(emails.map((e) => e.trim()).filter((e) => e.includes('@')))]
  const failed: string[] = []
  for (const email of cleaned) {
    const message = `I shared the list "${n.title.trim() || 'Shared list'}" with you in MyKeep. In MyKeep, choose Join a shared list and paste this file's link.`
    try {
      await googleApi(`${API}/drive/v3/files/${link.fileId}/permissions?sendNotificationEmail=true&emailMessage=${encodeURIComponent(message)}`, {
        method: 'POST', body: JSON.stringify({ role: 'writer', type: 'user', emailAddress: email }), headers: { 'Content-Type': 'application/json' },
      }, 'Google Drive')
    } catch { failed.push(email) }
  }
  const people = [...new Set([...link.sharedWith.split(','), ...cleaned.filter((e) => !failed.includes(e))].map((x) => x.trim()).filter(Boolean))].join(', ')
  set({ links: { ...state.links, [noteId]: { ...state.links[noteId], sharedWith: people } } })
  return { fileId: link.fileId, failed }
}

/** Adds a list someone shared with this account. Returns the note id. Call from a click. */
export async function join(linkOrId: string): Promise<string> {
  const fileId = parseDriveFileId(linkOrId)
  if (!fileId) throw new Error("That doesn't look like a Google Drive link.")
  const existing = Object.values(state.links).find((l) => l.fileId === fileId)
  if (existing) return existing.noteId
  await authorize(scopesFor(false))
  const doc = await download(fileId)
  const n = await store.createNote({ id: uuid(), title: doc.title, noteType: 'CHECKLIST', checklist: toChecklist(doc.items) }, 'Joined shared list')
  set({ links: { ...state.links, [n.id]: { noteId: n.id, fileId, isOwner: false, sharedWith: '', baseItems: doc.items, baseTitle: doc.title, lastSyncedAt: Date.now() } } })
  return n.id
}

/** Stops syncing on every device (the stop travels with Drive sync). The note and the file stay. */
export function stopSharing(noteId: string) {
  const link = state.links[noteId]
  if (!link) return
  const links = { ...state.links }
  delete links[noteId]
  const errors = { ...state.errors }
  delete errors[noteId]
  set({ links, errors, stopped: { ...state.stopped, [link.fileId]: Date.now() } })
}

export function hasLocalChanges(link: SharedLink): boolean {
  const n = store.noteById(link.noteId)
  return !!n && !isPrivate(n) && (!sameItems(itemsOf(n), link.baseItems) || n.title !== link.baseTitle)
}

/** Pulls, merges and pushes one list. Returns true when the note here changed. */
export async function syncOne(noteId: string): Promise<boolean> {
  const link = state.links[noteId]
  if (!link) return false
  const n = store.noteById(noteId)
  if (!n) { const links = { ...state.links }; delete links[noteId]; set({ links }); return false }
  // A note locked later stays put: its text must not go out.
  if (isPrivate(n)) return false
  if (!hasScopes(scopesFor(link.isOwner))) throw new Error('Open Shared lists and press Sync to reconnect Google Drive.')
  const remote = await download(link.fileId)
  const local = itemsOf(n)
  const merged = mergeItems(link.baseItems, local, remote.items)
  const title = mergeText(link.baseTitle, n.title, remote.title)
  const fresh = store.noteById(noteId)!
  const changedHere = !sameItems(merged, itemsOf(fresh)) || title !== fresh.title
  if (changedHere) await store.saveNote({ ...store.display(fresh), title, noteType: 'CHECKLIST', checklist: toChecklist(merged) })
  if (!sameItems(merged, remote.items) || title !== remote.title) await upload(link.fileId, { format: FORMAT, version: 1, title, updatedAt: Date.now(), items: merged })
  const current = state.links[noteId]
  if (current) set({ links: { ...state.links, [noteId]: { ...current, baseItems: merged, baseTitle: title, lastSyncedAt: Date.now() } } })
  return changedHere
}

let running: Promise<void> | null = null
/** Syncs every list (or only those with edits here) without showing Google screens. */
export function syncAll(onlyChanged = false, skipNoteId: string | null = null): Promise<void> {
  running ??= (async () => {
    if (!hasValidToken()) return
    for (const link of Object.values(state.links)) {
      if (link.noteId === skipNoteId || (onlyChanged && !hasLocalChanges(link))) continue
      try {
        await syncOne(link.noteId)
        if (state.errors[link.noteId]) { const errors = { ...state.errors }; delete errors[link.noteId]; set({ errors }, false) }
      } catch (e) {
        set({ errors: { ...state.errors, [link.noteId]: e instanceof Error ? e.message : String(e) } }, false)
      }
    }
  })().finally(() => { running = null })
  return running
}

/** "Sync now" on one list, from a click: asks Google for Drive access first if needed. */
export async function syncNowFromClick(noteId: string): Promise<boolean> {
  const link = state.links[noteId]
  if (!link) return false
  await authorize(scopesFor(link.isOwner))
  try {
    const changed = await syncOne(noteId)
    const errors = { ...state.errors }; delete errors[noteId]; set({ errors }, false)
    return changed
  } catch (e) {
    set({ errors: { ...state.errors, [noteId]: e instanceof Error ? e.message : String(e) } }, false)
    throw e
  }
}
