// The editable prompt library: the built-in presets (PROMPT_LIBRARY) plus the user's own presets
// and groups, minus the built-ins they hid. Kept on this device and in the Drive sync bundle
// (`promptLibrary`), so the phone and the web show the same library. Same rules on Android
// (PromptLibraryStore.kt): the whole library is one record, and the newer `updatedAt` wins.
import { useSyncExternalStore } from 'react'
import { uuid } from '../model'
import { PROMPT_LIBRARY } from './agent'

export interface CustomGroup { id: string; name: string }
export interface CustomPrompt { id: string; groupId: string; text: string }
export interface PromptLibraryData {
  updatedAt: number
  groups: CustomGroup[]
  prompts: CustomPrompt[]
  /** Built-in presets the user hid, by their text. */
  hidden: string[]
}

export interface LibraryPrompt { text: string; builtIn: boolean; id?: string }
export interface LibraryGroup { id: string; name: string; icon: string; builtIn: boolean; prompts: LibraryPrompt[]; hiddenCount: number }

export const EMPTY_LIBRARY: PromptLibraryData = { updatedAt: 0, groups: [], prompts: [], hidden: [] }
export const MAX_PROMPT_LENGTH = 500
export const MAX_GROUP_NAME = 40
// localStorage: small, and written at once, so an edit just before the tab closes is kept.
const STORE_KEY = 'mykeep.promptLibrary'
function save(data: PromptLibraryData) { try { localStorage.setItem(STORE_KEY, JSON.stringify(data)) } catch { /* storage full or blocked */ } }

/** Built-in groups first (with the user's own presets added to them), then the user's groups. */
export function resolveLibrary(lib: PromptLibraryData): LibraryGroup[] {
  const hidden = new Set(lib.hidden)
  const own = (groupId: string): LibraryPrompt[] => lib.prompts.filter((p) => p.groupId === groupId).map((p) => ({ text: p.text, builtIn: false, id: p.id }))
  return [
    ...PROMPT_LIBRARY.map((g) => ({
      id: g.id, name: g.group, icon: g.icon, builtIn: true,
      prompts: [...g.prompts.filter((p) => !hidden.has(p)).map((text) => ({ text, builtIn: true })), ...own(g.id)],
      hiddenCount: g.prompts.filter((p) => hidden.has(p)).length,
    })),
    ...lib.groups.map((g) => ({ id: g.id, name: g.name, icon: 'bookmark', builtIn: false, prompts: own(g.id), hiddenCount: 0 })),
  ]
}

/** Every built-in preset the user hid, with its group; a preset in two groups is listed once. */
export function hiddenBuiltIns(lib: PromptLibraryData): { group: string; text: string }[] {
  const hidden = new Set(lib.hidden)
  const seen = new Set<string>()
  return PROMPT_LIBRARY.flatMap((g) => g.prompts.filter((p) => hidden.has(p) && !seen.has(p) && !!seen.add(p)).map((text) => ({ group: g.group, text })))
}

/** Reads a library from the sync bundle or storage, dropping anything malformed. */
export function sanitize(raw: unknown): PromptLibraryData | null {
  if (!raw || typeof raw !== 'object') return null
  const r = raw as Record<string, unknown>
  const str = (v: unknown, max: number) => (typeof v === 'string' ? v.trim().slice(0, max) : '')
  const groups = (Array.isArray(r.groups) ? r.groups : []).flatMap((g): CustomGroup[] => {
    const id = str((g as CustomGroup)?.id, 80); const name = str((g as CustomGroup)?.name, MAX_GROUP_NAME)
    return id && name ? [{ id, name }] : []
  })
  const groupIds = new Set([...PROMPT_LIBRARY.map((g) => g.id), ...groups.map((g) => g.id)])
  const prompts = (Array.isArray(r.prompts) ? r.prompts : []).flatMap((p): CustomPrompt[] => {
    const id = str((p as CustomPrompt)?.id, 80); const text = str((p as CustomPrompt)?.text, MAX_PROMPT_LENGTH); const groupId = str((p as CustomPrompt)?.groupId, 80)
    return id && text && groupIds.has(groupId) ? [{ id, groupId, text }] : []
  })
  const hidden = (Array.isArray(r.hidden) ? r.hidden : []).filter((h): h is string => typeof h === 'string')
  const updatedAt = typeof r.updatedAt === 'number' && Number.isFinite(r.updatedAt) ? r.updatedAt : 0
  return { updatedAt, groups, prompts, hidden: [...new Set(hidden)] }
}

/** The library to keep after a sync: the newer one wins as a whole; an absent remote changes nothing. */
export function mergeLibrary(local: PromptLibraryData, remote: unknown): PromptLibraryData {
  const r = sanitize(remote)
  return r && r.updatedAt > local.updatedAt ? r : local
}

// ---------------- State ----------------
let lib: PromptLibraryData = EMPTY_LIBRARY
const listeners = new Set<() => void>()
const editListeners = new Set<() => void>()
const emit = () => listeners.forEach((l) => l())

export function loadPromptLibrary() {
  try { lib = sanitize(JSON.parse(localStorage.getItem(STORE_KEY) ?? 'null')) ?? EMPTY_LIBRARY } catch { lib = EMPTY_LIBRARY }
  emit()
}
export const getPromptLibrary = () => lib
export function usePromptLibrary(): PromptLibraryData {
  return useSyncExternalStore((l) => { listeners.add(l); return () => listeners.delete(l) }, () => lib)
}
/** Called after each change made on this device (the Drive sync listens to push it). */
export function onLocalEdit(l: () => void): () => void { editListeners.add(l); return () => editListeners.delete(l) }

function commit(next: Omit<PromptLibraryData, 'updatedAt'>) {
  lib = { ...next, updatedAt: Math.max(Date.now(), lib.updatedAt + 1) }
  save(lib)
  emit()
  editListeners.forEach((l) => l())
}

/** Adopts the library from the sync bundle when it is newer. */
export function mergeFromBundle(remote: unknown) {
  const next = mergeLibrary(lib, remote)
  if (next === lib) return
  lib = next
  save(lib)
  emit()
}

// ---------------- Edits ----------------
export function addGroup(name: string): string {
  const id = 'g-' + uuid()
  commit({ ...lib, groups: [...lib.groups, { id, name: name.trim().slice(0, MAX_GROUP_NAME) }] })
  return id
}
export function renameGroup(id: string, name: string) {
  commit({ ...lib, groups: lib.groups.map((g) => (g.id === id ? { ...g, name: name.trim().slice(0, MAX_GROUP_NAME) } : g)) })
}
/** Deletes one of the user's groups and the presets in it. */
export function deleteGroup(id: string) {
  commit({ ...lib, groups: lib.groups.filter((g) => g.id !== id), prompts: lib.prompts.filter((p) => p.groupId !== id) })
}
export function addPrompt(groupId: string, text: string): string {
  const id = 'p-' + uuid()
  commit({ ...lib, prompts: [...lib.prompts, { id, groupId, text: text.trim().slice(0, MAX_PROMPT_LENGTH) }] })
  return id
}
export function editPrompt(id: string, text: string, groupId: string) {
  commit({ ...lib, prompts: lib.prompts.map((p) => (p.id === id ? { ...p, text: text.trim().slice(0, MAX_PROMPT_LENGTH), groupId } : p)) })
}
export function deletePrompt(id: string) {
  commit({ ...lib, prompts: lib.prompts.filter((p) => p.id !== id) })
}
/** A built-in preset can't change, so editing one hides it and makes the user's own copy. */
export function replaceBuiltIn(builtInText: string, groupId: string, text: string): string {
  const id = 'p-' + uuid()
  commit({ ...lib, hidden: [...new Set([...lib.hidden, builtInText])], prompts: [...lib.prompts, { id, groupId, text: text.trim().slice(0, MAX_PROMPT_LENGTH) }] })
  return id
}
export function hideBuiltIn(text: string) {
  commit({ ...lib, hidden: [...new Set([...lib.hidden, text])] })
}
export function showBuiltIn(text: string) {
  commit({ ...lib, hidden: lib.hidden.filter((h) => h !== text) })
}
export function showAllBuiltIns() {
  commit({ ...lib, hidden: [] })
}
