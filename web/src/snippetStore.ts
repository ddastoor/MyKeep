// Device-local store for reusable text snippets (persisted in localStorage under 'mykeep.snippets').
import { useSyncExternalStore } from 'react'
import { decodeSnippets, deleteSnippet as removeFromList, encodeSnippets, upsertSnippet, type TextSnippet } from './domain/knowledgeTools'

const KEY = 'mykeep.snippets'
const listeners = new Set<() => void>()

let cachedRaw: string | null | undefined = undefined
let cachedList: TextSnippet[] = []

function readStorage(): string | null {
  try { return localStorage.getItem(KEY) } catch { return null }
}

function writeStorage(raw: string): void {
  try { localStorage.setItem(KEY, raw) } catch { /* quota or private mode */ }
}

function notify() {
  for (const l of listeners) l()
}

export function getSnippets(): TextSnippet[] {
  const raw = readStorage()
  if (raw !== cachedRaw) {
    cachedRaw = raw
    cachedList = decodeSnippets(raw)
  }
  return cachedList
}

export function saveSnippet(snippet: TextSnippet): TextSnippet[] {
  const next = upsertSnippet(getSnippets(), snippet)
  const raw = encodeSnippets(next)
  cachedRaw = raw
  cachedList = next
  writeStorage(raw)
  notify()
  return next
}

export function deleteSnippet(id: string): TextSnippet[] {
  const next = removeFromList(getSnippets(), id)
  const raw = encodeSnippets(next)
  cachedRaw = raw
  cachedList = next
  writeStorage(raw)
  notify()
  return next
}

export function useSnippets(): TextSnippet[] {
  return useSyncExternalStore(
    (cb) => {
      listeners.add(cb)
      const onStorage = (e: StorageEvent) => { if (e.key === KEY) cb() }
      window.addEventListener('storage', onStorage)
      return () => {
        listeners.delete(cb)
        window.removeEventListener('storage', onStorage)
      }
    },
    getSnippets,
  )
}
