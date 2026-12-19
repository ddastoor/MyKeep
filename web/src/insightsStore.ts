// Device preferences and actions for the knowledge and insight features (Ask MyKeep, dashboard,
// habits, journal, clipboard). Kept apart from store.ts; the notes themselves go through it.
import { useSyncExternalStore } from 'react'
import * as db from './db'
import * as store from './store'
import { isPrivate, type Note } from './model'
import {
  CLIPBOARD_FINGERPRINT, HABIT_FINGERPRINT, addClip, findJournal, journalKey, journalPrompt, journalTitle, normalizeDashboard,
  orderBetween, pushRecentSearch, toggleHabitDay, type DashboardCard,
} from './domain/insights'

export interface InsightPrefs {
  recentSearches: string[]
  /** Dashboard cards in the order shown; cards not listed are hidden. Null = default. */
  dashboardCards: string[] | null
  /** Create today's journal entry automatically when MyKeep opens. */
  autoJournal: boolean
  /** Ask for the passkey when MyKeep opens (whole-app lock). */
  appLock: boolean
  /** Passkey (WebAuthn credential id, base64) that unlocks the app. */
  appLockCredId: string
  /** How the notes grid is sorted: by last edit (default) or the user's own order. */
  sortMode: 'edited' | 'custom'
  /** Newest clip already offered from another device, so it is offered once. */
  lastClipSeen: string
}
const DEFAULTS: InsightPrefs = { recentSearches: [], dashboardCards: null, autoJournal: false, appLock: false, appLockCredId: '', sortMode: 'edited', lastClipSeen: '' }
const KEY = 'insightPrefs'

let prefs: InsightPrefs = DEFAULTS
const listeners = new Set<() => void>()
let loaded: Promise<void> | null = null

export function loadPrefs(): Promise<void> {
  loaded ??= db.kvGet<Partial<InsightPrefs>>(KEY).then((p) => { prefs = { ...DEFAULTS, ...(p ?? {}) }; listeners.forEach((l) => l()) }).catch(() => undefined)
  return loaded
}
export function getPrefs(): InsightPrefs { return prefs }
export function usePrefs(): InsightPrefs {
  return useSyncExternalStore((l) => { listeners.add(l); void loadPrefs(); return () => listeners.delete(l) }, () => prefs)
}
export async function updatePrefs(patch: Partial<InsightPrefs>) {
  prefs = { ...prefs, ...patch }
  listeners.forEach((l) => l())
  await db.kvSet(KEY, prefs)
}

export function rememberSearch(q: string) {
  const next = pushRecentSearch(prefs.recentSearches, q)
  if (next !== prefs.recentSearches && next.join('\n') !== prefs.recentSearches.join('\n')) void updatePrefs({ recentSearches: next })
}

export function dashboardCards(): DashboardCard[] {
  return normalizeDashboard(prefs.dashboardCards)
}

// ---------------- Journal ----------------
/** Opens today's journal entry, creating it with today's prompt when needed. */
export async function openOrCreateJournal(now = Date.now()): Promise<{ note: Note; created: boolean }> {
  const existing = findJournal(store.displayNotes(), now)
  if (existing) return { note: existing, created: false }
  const note = await store.createNote({ title: journalTitle(now), body: `${journalPrompt(now)}\n\n`, sourceFingerprint: journalKey(now) }, 'Journal entry')
  return { note, created: true }
}

// ---------------- Habits ----------------
export async function createHabit(name: string): Promise<Note> {
  return store.createNote({ title: name.trim(), body: '', sourceFingerprint: HABIT_FINGERPRINT, colorKey: 'GREEN' }, 'New habit')
}

export async function toggleHabit(id: string, day: string) {
  const n = store.noteById(id)
  if (!n) return
  await store.saveNote({ ...n, body: toggleHabitDay(n.body, day) })
}

// ---------------- Cross-device clipboard ----------------
export function deviceName(): string {
  const ua = navigator.userAgent
  const browser = /Edg\//.test(ua) ? 'Edge' : /Chrome\//.test(ua) ? 'Chrome' : /Firefox\//.test(ua) ? 'Firefox' : /Safari\//.test(ua) ? 'Safari' : 'browser'
  const os = /Windows/.test(ua) ? 'Windows' : /Mac OS/.test(ua) ? 'Mac' : /Android/.test(ua) ? 'Android' : /Linux/.test(ua) ? 'Linux' : ''
  return `Web (${browser}${os ? ` on ${os}` : ''})`
}

export function clipboardNote(): Note | null {
  return store.displayNotes().find((n) => n.sourceFingerprint === CLIPBOARD_FINGERPRINT && !n.isTrashed) ?? null
}

/** Adds [text] to the synced Clipboard note, which the phone offers to copy. */
export async function sendClip(text: string) {
  if (!text.trim()) return
  const existing = clipboardNote()
  const body = addClip(existing?.body ?? '', text, deviceName())
  if (existing) await store.saveNote({ ...existing, body })
  else await store.createNote({ title: 'Clipboard', body, sourceFingerprint: CLIPBOARD_FINGERPRINT, isPinned: false }, 'Clipboard')
  await updatePrefs({ lastClipSeen: body.split('\n')[0] })
}

// ---------------- Custom order ----------------
/**
 * Moves [id] to just before [beforeId] (or to the end when null) within [list], the notes in their
 * current custom order. Notes that share an order value are numbered first, so one move changes
 * only one note from then on. Locked notes keep their place.
 */
export async function moveInCustomOrder(list: Note[], id: string, beforeId: string | null) {
  const movable = list.filter((n) => !isPrivate(n))
  const orders = movable.map((n) => n.manualOrder ?? 0)
  if (new Set(orders).size !== orders.length) {
    for (const [i, n] of movable.entries()) if ((n.manualOrder ?? 0) !== i) await store.saveNote({ ...n, manualOrder: i })
  }
  const fresh = movable.map((n) => store.noteById(n.id) ?? n)
  const rest = fresh.filter((n) => n.id !== id)
  const at = beforeId ? rest.findIndex((n) => n.id === beforeId) : rest.length
  const prev = at > 0 ? rest[at - 1].manualOrder ?? 0 : null
  const next = at >= 0 && at < rest.length ? rest[at].manualOrder ?? 0 : null
  const me = store.noteById(id)
  if (me && !isPrivate(me)) await store.saveNote({ ...me, manualOrder: orderBetween(prev, next) })
}

export function sortCustom(notes: Note[]): Note[] {
  return [...notes].sort((a, b) => (a.manualOrder ?? 0) - (b.manualOrder ?? 0) || b.updatedAt - a.updatedAt)
}
