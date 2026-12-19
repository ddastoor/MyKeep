// IndexedDB storage. Notes are stored as they would be in Room: locked and sensitive notes keep
// their text sealed. Attachment bytes (images, drawings, voice) live in the `blobs` store.
import { openDB, type DBSchema, type IDBPDatabase } from 'idb'
import type { Note, NoteTemplate, NoteVersion, Tag } from './model'

interface MyKeepDB extends DBSchema {
  notes: { key: string; value: Note }
  tags: { key: string; value: Tag }
  versions: { key: string; value: NoteVersion; indexes: { noteId: string } }
  templates: { key: string; value: NoteTemplate }
  blobs: { key: string; value: Blob }
  kv: { key: string; value: unknown }
}

let dbPromise: Promise<IDBPDatabase<MyKeepDB>> | null = null

export function db(): Promise<IDBPDatabase<MyKeepDB>> {
  if (!dbPromise) {
    dbPromise = openDB<MyKeepDB>('mykeep', 1, {
      upgrade(d) {
        d.createObjectStore('notes', { keyPath: 'id' })
        d.createObjectStore('tags', { keyPath: 'id' })
        const v = d.createObjectStore('versions', { keyPath: 'id' })
        v.createIndex('noteId', 'noteId')
        d.createObjectStore('templates', { keyPath: 'id' })
        d.createObjectStore('blobs')
        d.createObjectStore('kv')
      },
    })
  }
  return dbPromise
}

export async function getAll() {
  const d = await db()
  const [notes, tags, templates] = await Promise.all([d.getAll('notes'), d.getAll('tags'), d.getAll('templates')])
  return { notes, tags, templates }
}

export async function putNote(note: Note) {
  await (await db()).put('notes', note)
}
export async function putNotes(notes: Note[]) {
  const tx = (await db()).transaction('notes', 'readwrite')
  await Promise.all([...notes.map((n) => tx.store.put(n)), tx.done])
}
export async function deleteNote(id: string, attachmentIds: string[]) {
  const d = await db()
  const tx = d.transaction(['notes', 'versions', 'blobs'], 'readwrite')
  await tx.objectStore('notes').delete(id)
  const vs = await tx.objectStore('versions').index('noteId').getAllKeys(id)
  for (const k of vs) await tx.objectStore('versions').delete(k)
  for (const a of attachmentIds) await tx.objectStore('blobs').delete(a)
  await tx.done
}
export async function putTag(tag: Tag) {
  await (await db()).put('tags', tag)
}
export async function deleteTag(id: string) {
  await (await db()).delete('tags', id)
}
export async function putTemplate(t: NoteTemplate) {
  await (await db()).put('templates', t)
}
export async function deleteTemplate(id: string) {
  await (await db()).delete('templates', id)
}
export async function versionsFor(noteId: string): Promise<NoteVersion[]> {
  const list = await (await db()).getAllFromIndex('versions', 'noteId', noteId)
  return list.sort((a, b) => b.savedAt - a.savedAt)
}
export async function putVersion(v: NoteVersion) {
  await (await db()).put('versions', v)
}
export async function deleteVersion(id: string) {
  await (await db()).delete('versions', id)
}
export async function getBlob(id: string): Promise<Blob | undefined> {
  return (await db()).get('blobs', id)
}
export async function putBlob(id: string, blob: Blob) {
  await (await db()).put('blobs', blob, id)
}
export async function deleteBlob(id: string) {
  await (await db()).delete('blobs', id)
}
export async function blobKeys(): Promise<string[]> {
  return (await (await db()).getAllKeys('blobs')) as string[]
}
export async function kvGet<T>(key: string): Promise<T | undefined> {
  return (await (await db()).get('kv', key)) as T | undefined
}
export async function kvSet(key: string, value: unknown) {
  await (await db()).put('kv', value, key)
}
export async function kvDelete(key: string) {
  await (await db()).delete('kv', key)
}
export async function clearAll() {
  const d = await db()
  for (const s of ['notes', 'tags', 'versions', 'templates', 'blobs', 'kv'] as const) await d.clear(s)
}
