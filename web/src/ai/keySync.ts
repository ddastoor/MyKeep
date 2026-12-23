// Opt-in end-to-end encrypted AI key sync through a dedicated file (`mykeep_ai_key.enc.json`)
// in the user's hidden Google Drive appDataFolder. Byte-for-byte compatible with Android
// (com.example.ai.AiKeySyncCrypto): Argon2id (kdf.ts) -> 256-bit AES-GCM (`mkv1:`, vault.ts).
//
// Plaintext API keys and passphrases are NEVER written to Drive, exports, note bundles, or
// local sync metadata. Only the encrypted envelope and non-secret display metadata are kept.
import { useSyncExternalStore } from 'react'
import * as kdf from '../kdf'
import * as vault from '../vault'
import type { ProviderId } from './providers'

export const AI_KEY_SYNC_FILE = 'mykeep_ai_key.enc.json'
export const AI_KEY_SYNC_SCHEMA = 1
export const MIN_SYNC_PASSPHRASE = 8
const VALID_PROVIDERS = new Set<string>(['gemini', 'openai', 'anthropic'])
const META_KEY = 'mykeep-ai-sync-v1'

/** Plaintext configuration sealed inside `AiKeySyncEnvelope.ciphertext`. */
export interface AiKeySyncPayload {
  v: 1
  provider: ProviderId
  apiKey: string
  backupKey: string | null
  model: string
  efforts: Record<string, string>
  serperKey: string | null
  savedAt: number
}

/** Zero-knowledge JSON envelope stored in Google Drive appDataFolder (`mykeep_ai_key.enc.json`). */
export interface AiKeySyncEnvelope {
  schemaVersion: 1
  provider: ProviderId
  updatedAt: number
  updatedBy: string
  kdf: string
  ciphertext: string
}

/** Local non-secret sync metadata (persisted in localStorage; contains no plaintext secrets). */
export interface AiKeySyncState {
  syncEnabled: boolean
  lastSyncedAt: number
  remoteEnvelope: AiKeySyncEnvelope | null
  pendingUpload: AiKeySyncEnvelope | null
  pendingDeleteRemote: boolean
  dismissedRemoteAt: number
}

const DEFAULT_STATE: AiKeySyncState = {
  syncEnabled: false,
  lastSyncedAt: 0,
  remoteEnvelope: null,
  pendingUpload: null,
  pendingDeleteRemote: false,
  dismissedRemoteAt: 0,
}

export function isValidProvider(p: unknown): p is ProviderId {
  return typeof p === 'string' && VALID_PROVIDERS.has(p)
}

export function parseEnvelope(raw: unknown): AiKeySyncEnvelope | null {
  let obj: unknown = raw
  if (typeof raw === 'string') {
    try { obj = JSON.parse(raw) } catch { return null }
  }
  if (!obj || typeof obj !== 'object') return null
  const r = obj as Record<string, unknown>
  if (r.schemaVersion !== AI_KEY_SYNC_SCHEMA) return null
  if (!isValidProvider(r.provider)) return null
  if (typeof r.updatedAt !== 'number' || !Number.isFinite(r.updatedAt) || r.updatedAt <= 0) return null
  if (typeof r.kdf !== 'string' || !r.kdf.startsWith(`${kdf.ARGON2ID}$`)) return null
  if (!kdf.parseSpec(r.kdf)) return null
  if (typeof r.ciphertext !== 'string' || !vault.isSealed(r.ciphertext)) return null
  return {
    schemaVersion: 1,
    provider: r.provider,
    updatedAt: Math.trunc(r.updatedAt),
    updatedBy: typeof r.updatedBy === 'string' ? r.updatedBy.slice(0, 120) : '',
    kdf: r.kdf,
    ciphertext: r.ciphertext,
  }
}

/**
 * Encrypts [payload] with Argon2id + AES-256-GCM (`mkv1:`) under [passphrase].
 * Enforces [MIN_SYNC_PASSPHRASE] unless [allowShortForTests] is explicitly set.
 */
export async function sealSyncEnvelope(
  payload: Omit<AiKeySyncPayload, 'v'> & { v?: 1 },
  passphrase: string,
  updatedBy: string,
  params: kdf.KdfParams = kdf.DEFAULT_PARAMS,
  updatedAt = Date.now(),
): Promise<AiKeySyncEnvelope> {
  if (passphrase.length < MIN_SYNC_PASSPHRASE) {
    throw new Error(`Use at least ${MIN_SYNC_PASSPHRASE} characters for your AI sync passphrase.`)
  }
  const cleanKey = payload.apiKey.trim()
  if (!cleanKey) throw new Error('API key is empty.')
  const cleanEfforts: Record<string, string> = {}
  for (const [k, v] of Object.entries(payload.efforts ?? {})) {
    if (k.trim() && typeof v === 'string' && v.trim()) cleanEfforts[k] = v.trim()
  }
  const inner: AiKeySyncPayload = {
    v: 1,
    provider: payload.provider,
    apiKey: cleanKey,
    backupKey: payload.backupKey?.trim() || null,
    model: payload.model.trim(),
    efforts: cleanEfforts,
    serperKey: payload.serperKey?.trim() || null,
    savedAt: Math.trunc(payload.savedAt || updatedAt),
  }
  const spec = kdf.newSpec(params)
  const key = await vault.deriveWrappingKey(passphrase, spec)
  const ciphertext = await vault.seal(JSON.stringify(inner), key)
  if (!vault.isSealed(ciphertext)) throw new Error('Failed to encrypt AI key envelope.')
  return {
    schemaVersion: 1,
    provider: inner.provider,
    updatedAt: Math.trunc(updatedAt),
    updatedBy: updatedBy.trim().slice(0, 120),
    kdf: spec,
    ciphertext,
  }
}

/**
 * Decrypts [envelope] with [passphrase]. Returns null on wrong passphrase, malformed envelope,
 * tampered ciphertext, or outer/inner provider mismatch.
 */
export async function openSyncEnvelope(envelope: AiKeySyncEnvelope, passphrase: string): Promise<AiKeySyncPayload | null> {
  const valid = parseEnvelope(envelope)
  if (!valid || !passphrase) return null
  const spec = kdf.parseSpec(valid.kdf)
  if (!spec || spec.kind !== 'argon2id') return null
  try {
    const key = await vault.deriveWrappingKey(passphrase, valid.kdf)
    const plain = await vault.open(valid.ciphertext, key)
    if (plain == null) return null
    const parsed = JSON.parse(plain) as Record<string, unknown>
    if (!parsed || typeof parsed !== 'object') return null
    if (parsed.v !== 1) return null
    if (!isValidProvider(parsed.provider) || parsed.provider !== valid.provider) return null
    if (typeof parsed.apiKey !== 'string' || !parsed.apiKey.trim()) return null
    const efforts: Record<string, string> = {}
    if (parsed.efforts && typeof parsed.efforts === 'object' && !Array.isArray(parsed.efforts)) {
      for (const [k, v] of Object.entries(parsed.efforts as Record<string, unknown>)) {
        if (k.trim() && typeof v === 'string' && v.trim()) efforts[k] = v.trim()
      }
    }
    return {
      v: 1,
      provider: parsed.provider,
      apiKey: parsed.apiKey.trim(),
      backupKey: typeof parsed.backupKey === 'string' && parsed.backupKey.trim() ? parsed.backupKey.trim() : null,
      model: typeof parsed.model === 'string' ? parsed.model.trim() : '',
      efforts,
      serperKey: typeof parsed.serperKey === 'string' && parsed.serperKey.trim() ? parsed.serperKey.trim() : null,
      savedAt: typeof parsed.savedAt === 'number' && Number.isFinite(parsed.savedAt) ? Math.trunc(parsed.savedAt) : valid.updatedAt,
    }
  } catch {
    return null
  }
}

// ---------------- Local Sync State Store ----------------

function readState(): AiKeySyncState {
  try {
    if (typeof localStorage === 'undefined') return { ...DEFAULT_STATE }
    const raw = localStorage.getItem(META_KEY)
    if (!raw) return { ...DEFAULT_STATE }
    const p = JSON.parse(raw) as Partial<AiKeySyncState>
    return {
      syncEnabled: p.syncEnabled === true,
      lastSyncedAt: typeof p.lastSyncedAt === 'number' && Number.isFinite(p.lastSyncedAt) ? Math.trunc(p.lastSyncedAt) : 0,
      remoteEnvelope: parseEnvelope(p.remoteEnvelope),
      pendingUpload: parseEnvelope(p.pendingUpload),
      pendingDeleteRemote: p.pendingDeleteRemote === true,
      dismissedRemoteAt: typeof p.dismissedRemoteAt === 'number' && Number.isFinite(p.dismissedRemoteAt) ? Math.trunc(p.dismissedRemoteAt) : 0,
    }
  } catch {
    return { ...DEFAULT_STATE }
  }
}

let snapshot: AiKeySyncState = readState()
const listeners = new Set<() => void>()

function writeState(next: AiKeySyncState) {
  snapshot = next
  try {
    if (typeof localStorage !== 'undefined') localStorage.setItem(META_KEY, JSON.stringify(next))
  } catch { /* ignore storage quota/blocked errors */ }
  listeners.forEach((l) => l())
}

if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
  window.addEventListener('storage', (e) => {
    if (e.key === null || e.key === META_KEY) {
      snapshot = readState()
      listeners.forEach((l) => l())
    }
  })
}

export function subscribe(l: () => void) { listeners.add(l); return () => { listeners.delete(l) } }
export function getSyncState(): AiKeySyncState { return snapshot }
export function useAiKeySyncState(): AiKeySyncState { return useSyncExternalStore(subscribe, getSyncState) }

/** True when this browser has no local AI key, and an encrypted synced key exists in Drive. */
export function hasImportableRemote(state: AiKeySyncState, localConfigured: boolean): boolean {
  return !localConfigured && !state.pendingDeleteRemote && state.remoteEnvelope != null
}

/** True when this browser already has an AI key, and Drive has a newer synced envelope not yet applied or dismissed. */
export function hasNewerRemote(state: AiKeySyncState, localConfigured: boolean): boolean {
  const remote = state.remoteEnvelope
  if (!localConfigured || !remote || state.pendingDeleteRemote) return false
  return remote.updatedAt > state.lastSyncedAt && remote.updatedAt > state.dismissedRemoteAt
}

export function stageSyncUpload(envelope: AiKeySyncEnvelope) {
  const cur = readState()
  writeState({
    ...cur,
    syncEnabled: true,
    pendingUpload: envelope,
    pendingDeleteRemote: false,
  })
}

export function markSyncUploaded(envelope: AiKeySyncEnvelope) {
  const cur = readState()
  writeState({
    ...cur,
    syncEnabled: true,
    lastSyncedAt: Math.max(cur.lastSyncedAt, envelope.updatedAt),
    remoteEnvelope: envelope,
    pendingUpload: cur.pendingUpload && cur.pendingUpload.updatedAt <= envelope.updatedAt ? null : cur.pendingUpload,
    pendingDeleteRemote: false,
    dismissedRemoteAt: Math.max(cur.dismissedRemoteAt, envelope.updatedAt),
  })
}

export function markImportedRemote(envelope: AiKeySyncEnvelope) {
  const cur = readState()
  writeState({
    ...cur,
    syncEnabled: true,
    lastSyncedAt: Math.max(cur.lastSyncedAt, envelope.updatedAt),
    remoteEnvelope: envelope,
    pendingUpload: null,
    pendingDeleteRemote: false,
    dismissedRemoteAt: Math.max(cur.dismissedRemoteAt, envelope.updatedAt),
  })
}

export function setRemoteEnvelope(envelope: AiKeySyncEnvelope | null) {
  const cur = readState()
  const same = JSON.stringify(cur.remoteEnvelope) === JSON.stringify(envelope)
  if (same) return
  writeState({
    ...cur,
    remoteEnvelope: envelope,
    // If another device deleted the remote file and we have nothing pending, keep local sync off?
    // Keep syncEnabled as-is unless user turned it off, so user sees clear status; clear dismissed if null.
    dismissedRemoteAt: envelope ? cur.dismissedRemoteAt : 0,
  })
}

export function dismissRemoteEnvelope(updatedAt: number) {
  const cur = readState()
  writeState({
    ...cur,
    dismissedRemoteAt: Math.max(cur.dismissedRemoteAt, Math.trunc(updatedAt)),
  })
}

export function stageRemoteDelete() {
  const cur = readState()
  writeState({
    ...cur,
    syncEnabled: false,
    pendingUpload: null,
    pendingDeleteRemote: true,
    remoteEnvelope: null,
  })
}

export function markRemoteDeleted() {
  const cur = readState()
  writeState({
    ...cur,
    syncEnabled: false,
    lastSyncedAt: 0,
    remoteEnvelope: null,
    pendingUpload: null,
    pendingDeleteRemote: false,
    dismissedRemoteAt: 0,
  })
}

export function disableSyncLocal() {
  const cur = readState()
  writeState({
    ...cur,
    syncEnabled: false,
    pendingUpload: null,
  })
}

export function resetSyncStateForTests() {
  try { if (typeof localStorage !== 'undefined') localStorage.removeItem(META_KEY) } catch { /* ignore */ }
  snapshot = { ...DEFAULT_STATE }
  listeners.forEach((l) => l())
}
