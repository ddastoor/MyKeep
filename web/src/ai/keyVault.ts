// Where the web app keeps the user's AI key: in this browser only, encrypted with a password the
// user picks (PBKDF2 → AES-GCM). The key is never synced, backed up or exported. Once unlocked it
// lives in memory only and locks again after a stretch of no use. The Android app does the same
// with the Android Keystore and the screen lock (com.example.ai.AiKeyStore).
import { useSyncExternalStore } from 'react'
import { providerInfo, type AiConfig, type ProviderId } from './providers'

const STORE_KEY = 'mykeep-ai-key-v1'
const PREFS_KEY = 'mykeep-ai-prefs-v1'
const ITERATIONS = 310_000

export interface SealedKey { provider: ProviderId; model: string; salt: string; iv: string; data: string; iterations: number; savedAt: number }
export interface AiPrefs {
  /** Minutes without AI use before the key locks again. */
  idleMinutes: number
  /** The user's own prompts, kept for one-tap reuse. */
  savedPrompts: string[]
}
export const DEFAULT_PREFS: AiPrefs = { idleMinutes: 15, savedPrompts: [] }

const b64 = (b: ArrayBuffer | Uint8Array) => btoa(String.fromCharCode(...new Uint8Array(b instanceof Uint8Array ? b : new Uint8Array(b))))
const unb64 = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0))

async function derive(password: string, salt: Uint8Array, iterations: number): Promise<CryptoKey> {
  const base = await crypto.subtle.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveKey'])
  return crypto.subtle.deriveKey({ name: 'PBKDF2', hash: 'SHA-256', salt: salt as BufferSource, iterations }, base, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt'])
}

export async function seal(apiKey: string, password: string, provider: ProviderId, model: string, iterations = ITERATIONS): Promise<SealedKey> {
  const salt = crypto.getRandomValues(new Uint8Array(16))
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const key = await derive(password, salt, iterations)
  const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv: iv as BufferSource }, key, new TextEncoder().encode(apiKey))
  return { provider, model, salt: b64(salt), iv: b64(iv), data: b64(data), iterations, savedAt: Date.now() }
}

/** The key, or null when the password is wrong. */
export async function unseal(sealed: SealedKey, password: string): Promise<string | null> {
  try {
    const key = await derive(password, unb64(sealed.salt), sealed.iterations)
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: unb64(sealed.iv) as BufferSource }, key, unb64(sealed.data) as BufferSource)
    return new TextDecoder().decode(plain)
  } catch { return null }
}

// ---------------- Session ----------------
interface Snapshot { sealed: SealedKey | null; unlocked: boolean; prefs: AiPrefs }
let apiKey: string | null = null
let lockTimer: ReturnType<typeof setTimeout> | null = null
let snapshot: Snapshot = { sealed: readSealed(), unlocked: false, prefs: readPrefs() }
const listeners = new Set<() => void>()

function readSealed(): SealedKey | null {
  try { const raw = localStorage.getItem(STORE_KEY); return raw ? JSON.parse(raw) as SealedKey : null } catch { return null }
}
function readPrefs(): AiPrefs {
  try { const raw = localStorage.getItem(PREFS_KEY); return raw ? { ...DEFAULT_PREFS, ...JSON.parse(raw) } : DEFAULT_PREFS } catch { return DEFAULT_PREFS }
}
function emit() {
  snapshot = { sealed: readSealed(), unlocked: apiKey != null, prefs: readPrefs() }
  listeners.forEach((l) => l())
}
export function subscribe(l: () => void) { listeners.add(l); return () => { listeners.delete(l) } }
export function getSnapshot(): Snapshot { return snapshot }
export function useAiState(): Snapshot { return useSyncExternalStore(subscribe, getSnapshot) }

/** True when the user has saved a key; every AI button is hidden until then. */
export function isConfigured(): boolean { return snapshot.sealed != null }
export function isUnlocked(): boolean { return apiKey != null }

function armTimer() {
  if (lockTimer) clearTimeout(lockTimer)
  const minutes = readPrefs().idleMinutes
  lockTimer = setTimeout(lock, Math.max(1, minutes) * 60_000)
}

/** Saves a new key, encrypted with [password], and leaves it unlocked. */
export async function saveKey(provider: ProviderId, model: string, key: string, password: string) {
  const sealed = await seal(key.trim(), password, provider, model || providerInfo(provider).defaultModel)
  localStorage.setItem(STORE_KEY, JSON.stringify(sealed))
  apiKey = key.trim()
  armTimer()
  emit()
}

export async function unlock(password: string): Promise<boolean> {
  const sealed = readSealed()
  if (!sealed) return false
  const key = await unseal(sealed, password)
  if (key == null) return false
  apiKey = key
  armTimer()
  emit()
  return true
}

export function lock() {
  apiKey = null
  if (lockTimer) clearTimeout(lockTimer)
  lockTimer = null
  emit()
}

/** Removes the key from this browser for good. */
export function deleteKey() {
  localStorage.removeItem(STORE_KEY)
  lock()
}

/** Changes the model (not secret, so no password needed). */
export function setModel(model: string) {
  const sealed = readSealed()
  if (!sealed) return
  localStorage.setItem(STORE_KEY, JSON.stringify({ ...sealed, model: model.trim() || providerInfo(sealed.provider).defaultModel }))
  emit()
}

export function updatePrefs(patch: Partial<AiPrefs>) {
  localStorage.setItem(PREFS_KEY, JSON.stringify({ ...readPrefs(), ...patch }))
  if (apiKey) armTimer()
  emit()
}

export function savePrompt(prompt: string) {
  const p = prompt.trim()
  if (!p) return
  const list = readPrefs().savedPrompts.filter((x) => x !== p)
  updatePrefs({ savedPrompts: [p, ...list].slice(0, 30) })
}
export function removePrompt(prompt: string) {
  updatePrefs({ savedPrompts: readPrefs().savedPrompts.filter((x) => x !== prompt) })
}

/** The config to call the model with; null when locked. Each use pushes the auto-lock back. */
export function config(): AiConfig | null {
  const sealed = readSealed()
  if (!sealed || apiKey == null) return null
  armTimer()
  return { provider: sealed.provider, model: sealed.model, apiKey }
}

/** For tests: forget the in-memory state. */
export function resetForTests() {
  apiKey = null
  if (lockTimer) clearTimeout(lockTimer)
  lockTimer = null
  emit()
}
