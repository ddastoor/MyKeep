// Where the web app keeps the user's AI key: in this browser only, encrypted with a password the
// user picks (Argon2id → AES-GCM; keys saved before Argon2id used PBKDF2 and are re-sealed on unlock). The key is never synced, backed up or exported. Once unlocked it
// lives in memory only and locks again after a stretch of no use. The Android app does the same
// with the Android Keystore and the screen lock (com.example.ai.AiKeyStore).
import { useSyncExternalStore } from 'react'
import { providerInfo, type AiConfig, type ProviderId } from './providers'
import * as kdf from '../kdf'
import { setGoogleImagesKey } from '../domain/webImages'
import type { AiKeySyncPayload } from './keySync'

const STORE_KEY = 'mykeep-ai-key-v1'
const PREFS_KEY = 'mykeep-ai-prefs-v1'
/** An optional second key for the same service, sealed with the same password. */
const BACKUP_KEY = 'mykeep-ai-backup-key-v1'
/** PBKDF2 iterations of keys saved before Argon2id. */
const LEGACY_ITERATIONS = 310_000

export interface SealedKey {
  provider: ProviderId; model: string; salt: string; iv: string; data: string
  /** "argon2id"; missing on keys saved before Argon2id, which used PBKDF2-HMAC-SHA256. */
  kdf?: string
  /** Argon2id passes, or PBKDF2 iterations on older keys. */
  iterations: number
  memoryKiB?: number
  parallelism?: number
  savedAt: number
}
export interface AiPrefs {
  /** Minutes without AI use before the key locks again. */
  idleMinutes: number
  /** The user's own prompts, kept for one-tap reuse. */
  savedPrompts: string[]
  /** Thinking effort picked for each model, keyed "provider:model". */
  efforts: Record<string, string>
  /** The models the saved key can chat with, as the provider listed them, and when. */
  modelList?: { provider: ProviderId; models: string[]; at: number }
  /** Make the weekly digest note by itself every Sunday (when the key is unlocked). */
  weeklyDigest: boolean
  /** When the last automatic weekly digest was made. */
  lastDigestAt: number
  /** Deeper insights: swap phone numbers, emails, card and ID numbers, passwords and addresses for stand-ins before sending. Off unless turned on. */
  maskPersonal: boolean
  /** With masking on, also mask the people the notes mention. */
  maskNames: boolean
}
export const DEFAULT_PREFS: AiPrefs = { idleMinutes: 15, savedPrompts: [], efforts: {}, weeklyDigest: false, lastDigestAt: 0, maskPersonal: false, maskNames: false }

const b64 = (b: ArrayBuffer | Uint8Array) => btoa(String.fromCharCode(...new Uint8Array(b instanceof Uint8Array ? b : new Uint8Array(b))))
const unb64 = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0))

async function derive(password: string, sealed: Pick<SealedKey, 'kdf' | 'iterations' | 'memoryKiB' | 'parallelism'>, salt: Uint8Array): Promise<CryptoKey> {
  let raw: Uint8Array
  if (sealed.kdf === kdf.ARGON2ID) {
    const params = { memoryKiB: sealed.memoryKiB ?? NaN, iterations: sealed.iterations, parallelism: sealed.parallelism ?? NaN }
    raw = await kdf.argon2id(password, salt, params)
  } else {
    raw = await kdf.pbkdf2(password, salt, sealed.iterations || LEGACY_ITERATIONS)
  }
  return crypto.subtle.importKey('raw', raw as BufferSource, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt'])
}

export async function seal(apiKey: string, password: string, provider: ProviderId, model: string, params: kdf.KdfParams = kdf.DEFAULT_PARAMS): Promise<SealedKey> {
  const salt = crypto.getRandomValues(new Uint8Array(16))
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const cost = { kdf: kdf.ARGON2ID, memoryKiB: params.memoryKiB, iterations: params.iterations, parallelism: params.parallelism }
  const key = await derive(password, cost, salt)
  const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv: iv as BufferSource }, key, new TextEncoder().encode(apiKey))
  return { provider, model, salt: b64(salt), iv: b64(iv), data: b64(data), ...cost, savedAt: Date.now() }
}

/** The key, or null when the password is wrong. */
export async function unseal(sealed: SealedKey, password: string): Promise<string | null> {
  try {
    const key = await derive(password, sealed, unb64(sealed.salt))
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: unb64(sealed.iv) as BufferSource }, key, unb64(sealed.data) as BufferSource)
    return new TextDecoder().decode(plain)
  } catch { return null }
}

/** True when [sealed] used an older KDF (or weaker cost) and should be sealed again once unlocked. */
export function needsReseal(sealed: SealedKey): boolean {
  return sealed.kdf !== kdf.ARGON2ID ||
    !kdf.isAtLeast({ memoryKiB: sealed.memoryKiB ?? 0, iterations: sealed.iterations, parallelism: sealed.parallelism ?? 0 }, kdf.DEFAULT_PARAMS)
}

// ---------------- Session ----------------
interface Snapshot { sealed: SealedKey | null; unlocked: boolean; prefs: AiPrefs; hasBackup: boolean }
let apiKey: string | null = null
let backupKey: string | null = null
/** Transient in-memory copy of the user's AI password while unlocked; cleared on lock/timeout/delete. Never stored. */
let sessionPassphrase: string | null = null
let lockTimer: ReturnType<typeof setTimeout> | null = null
let onSyncableChange: (() => void) | null = null
let snapshot: Snapshot = { sealed: readSealed(), unlocked: false, prefs: readPrefs(), hasBackup: readBackup() != null }
const listeners = new Set<() => void>()

function readSealed(): SealedKey | null {
  try { const raw = localStorage.getItem(STORE_KEY); return raw ? JSON.parse(raw) as SealedKey : null } catch { return null }
}
function readBackup(): SealedKey | null {
  try { const raw = localStorage.getItem(BACKUP_KEY); return raw ? JSON.parse(raw) as SealedKey : null } catch { return null }
}
function readPrefs(): AiPrefs {
  try { const raw = localStorage.getItem(PREFS_KEY); return raw ? { ...DEFAULT_PREFS, ...JSON.parse(raw) } : DEFAULT_PREFS } catch { return DEFAULT_PREFS }
}
function emit() {
  snapshot = { sealed: readSealed(), unlocked: apiKey != null, prefs: readPrefs(), hasBackup: readBackup() != null }
  listeners.forEach((l) => l())
}

/** Keeps open tabs in sync when the AI key, backup key, or AI prefs change in another tab. */
function syncFromStorage(changedKey: string | null) {
  if (changedKey !== null && changedKey !== STORE_KEY && changedKey !== BACKUP_KEY && changedKey !== PREFS_KEY) return
  if (changedKey === null || changedKey === STORE_KEY) {
    const prev = snapshot.sealed
    const next = readSealed()
    const keyChanged = !next || !prev || next.data !== prev.data || next.salt !== prev.salt || next.provider !== prev.provider
    if (keyChanged) {
      apiKey = null
      backupKey = null
      sessionPassphrase = null
      if (lockTimer) clearTimeout(lockTimer)
      lockTimer = null
    }
  } else if (changedKey === BACKUP_KEY) {
    backupKey = null
  }
  emit()
}

export function setOnSyncableChange(fn: (() => void) | null) { onSyncableChange = fn }
export function notifySyncableChange() { onSyncableChange?.() }
export function getSessionPassphrase(): string | null { return apiKey != null ? sessionPassphrase : null }

/** Returns the current unlocked AI key configuration for encrypted Drive sync, or null when locked. */
export function snapshotForSync(): Omit<AiKeySyncPayload, 'v' | 'serperKey'> | null {
  const sealed = readSealed()
  if (!sealed || apiKey == null) return null
  const prefs = readPrefs()
  return {
    provider: sealed.provider,
    apiKey,
    backupKey,
    model: sealed.model || providerInfo(sealed.provider).defaultModel,
    efforts: { ...prefs.efforts },
    savedAt: sealed.savedAt || Date.now(),
  }
}

if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
  window.addEventListener('storage', (e) => syncFromStorage(e.key))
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
  // A new key can see other models; forget the old key's list.
  updatePrefs({ modelList: undefined })
  localStorage.setItem(STORE_KEY, JSON.stringify(sealed))
  // A backup key belongs to the old key's service and password; the new key starts without one.
  localStorage.removeItem(BACKUP_KEY)
  backupKey = null
  apiKey = key.trim()
  sessionPassphrase = password
  armTimer()
  emit()
}

/**
 * Imports a decrypted cross-device AI key payload (from `mykeep_ai_key.enc.json`), sealing it
 * locally with [passphrase] (Argon2id + AES-GCM) and leaving it unlocked in memory.
 */
export async function importFromSyncPayload(payload: AiKeySyncPayload, passphrase: string) {
  const model = payload.model.trim() || providerInfo(payload.provider).defaultModel
  const sealed = await seal(payload.apiKey.trim(), passphrase, payload.provider, model)
  localStorage.setItem(STORE_KEY, JSON.stringify({ ...sealed, savedAt: payload.savedAt || sealed.savedAt }))
  if (payload.backupKey?.trim()) {
    const backup = await seal(payload.backupKey.trim(), passphrase, payload.provider, model)
    localStorage.setItem(BACKUP_KEY, JSON.stringify(backup))
    backupKey = payload.backupKey.trim()
  } else {
    localStorage.removeItem(BACKUP_KEY)
    backupKey = null
  }
  const curPrefs = readPrefs()
  localStorage.setItem(PREFS_KEY, JSON.stringify({
    ...curPrefs,
    modelList: undefined,
    efforts: { ...curPrefs.efforts, ...payload.efforts },
  }))
  if (payload.serperKey != null) setGoogleImagesKey(payload.serperKey)
  apiKey = payload.apiKey.trim()
  sessionPassphrase = passphrase
  armTimer()
  emit()
}

export async function unlock(password: string): Promise<boolean> {
  const sealed = readSealed()
  if (!sealed) return false
  const key = await unseal(sealed, password)
  if (key == null) return false
  if (needsReseal(sealed)) {
    // Saved before Argon2id: seal it again with the same password (same provider, model and date).
    try {
      const resealed = await seal(key, password, sealed.provider, sealed.model)
      if (JSON.stringify(readSealed()) === JSON.stringify(sealed)) {
        localStorage.setItem(STORE_KEY, JSON.stringify({ ...resealed, savedAt: sealed.savedAt }))
      }
    } catch { /* the old copy still opens */ }
  }
  apiKey = key
  sessionPassphrase = password
  const backup = readBackup()
  backupKey = backup ? await unseal(backup, password) : null
  armTimer()
  emit()
  return true
}

/**
 * Saves a backup key for the same service (say a free key from a second project), sealed with the
 * AI password. Returns false when the password is wrong.
 */
export async function saveBackupKey(key: string, password: string): Promise<boolean> {
  const sealed = readSealed()
  if (!sealed || (await unseal(sealed, password)) == null) return false
  const backup = await seal(key.trim(), password, sealed.provider, sealed.model)
  localStorage.setItem(BACKUP_KEY, JSON.stringify(backup))
  if (apiKey != null) {
    backupKey = key.trim()
    sessionPassphrase = password
  }
  emit()
  notifySyncableChange()
  return true
}

export function removeBackupKey() {
  localStorage.removeItem(BACKUP_KEY)
  backupKey = null
  emit()
  notifySyncableChange()
}

export function lock() {
  apiKey = null
  backupKey = null
  sessionPassphrase = null
  if (lockTimer) clearTimeout(lockTimer)
  lockTimer = null
  emit()
}

/** Removes the key from this browser for good. */
export function deleteKey() {
  localStorage.removeItem(STORE_KEY)
  localStorage.removeItem(BACKUP_KEY)
  lock()
}

/** Changes the model (not secret, so no password needed). */
export function setModel(model: string) {
  const sealed = readSealed()
  if (!sealed) return
  const next = model.trim() || providerInfo(sealed.provider).defaultModel
  if (next === sealed.model) return
  localStorage.setItem(STORE_KEY, JSON.stringify({ ...sealed, model: next }))
  emit()
  notifySyncableChange()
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
export const effortKey = (provider: ProviderId, model: string) => `${provider}:${model}`
/** Saves the thinking effort for a model; empty goes back to the model's default. */
export function setEffort(provider: ProviderId, model: string, effort: string) {
  const efforts = { ...readPrefs().efforts }
  if (effort) efforts[effortKey(provider, model)] = effort
  else delete efforts[effortKey(provider, model)]
  updatePrefs({ efforts })
  notifySyncableChange()
}
/** Keeps the key's model list (from the provider) for the Model menu. */
export function setModelList(provider: ProviderId, models: string[]) {
  updatePrefs({ modelList: { provider, models, at: Date.now() } })
}

export function removePrompt(prompt: string) {
  updatePrefs({ savedPrompts: readPrefs().savedPrompts.filter((x) => x !== prompt) })
}

/** The config to call the model with; null when locked. Each use pushes the auto-lock back. */
export function config(): AiConfig | null {
  const sealed = readSealed()
  if (!sealed || apiKey == null) return null
  armTimer()
  const effort = readPrefs().efforts[effortKey(sealed.provider, sealed.model)]
  return { provider: sealed.provider, model: sealed.model, apiKey, ...(effort ? { effort } : {}), ...(backupKey ? { backupKey } : {}) }
}

/** For tests: forget the in-memory state. */
export function resetForTests() {
  apiKey = null
  backupKey = null
  sessionPassphrase = null
  if (lockTimer) clearTimeout(lockTimer)
  lockTimer = null
  emit()
}
