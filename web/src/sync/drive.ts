// Google sign-in (Google Identity Services token flow) and two-way sync with the Android app
// through the same files in the Google Drive appDataFolder.
import { AUTO_SYNC, retryDelayMs, syncOverview } from '../domain/reliability'
import * as db from '../db'
import { recoveryPart, vaultRecoveryIsNewer } from '../vault'
import * as store from '../store'
import * as sharedLists from './sharedLists'
import * as promptLibrary from '../ai/promptLibrary'
import * as aiKeySync from '../ai/keySync'
import * as aiVault from '../ai/keyVault'
import { getGoogleImagesKey } from '../domain/webImages'
import { BUNDLE_FILE, MEDIA_PREFIX, buildBundle, mergeBundle, type DriveSyncBundle } from './bundle'

export const SCOPES = ['https://www.googleapis.com/auth/drive.appdata', 'openid', 'email'].join(' ')
const API = 'https://www.googleapis.com'

/**
 * The "Web client 1" OAuth client in Google Cloud project mykeep-518207 (authorized origin
 * https://ddastoor.github.io). A web client ID is public by design; it only works from that origin.
 */
const DEFAULT_CLIENT_ID = '283837681724-7h337jnc33k48dbddvrioim20nperl2r.apps.googleusercontent.com'

/** The web OAuth client id: pasted on the Sync screen, set at build time, or the default above. */
export function clientId(): string {
  return localStorage.getItem('mykeep.clientId') || (import.meta.env.VITE_GOOGLE_CLIENT_ID as string | undefined) || DEFAULT_CLIENT_ID
}
export function setClientId(id: string) {
  if (id.trim()) localStorage.setItem('mykeep.clientId', id.trim())
  else localStorage.removeItem('mykeep.clientId')
}

interface Token { value: string; expiresAt: number; scopes?: string[] }
let token: Token | null = (() => {
  try {
    const t = JSON.parse(sessionStorage.getItem('mykeep.token') ?? 'null') as Token | null
    return t && t.expiresAt > Date.now() + 60_000 ? t : null
  } catch { return null }
})()

export function hasValidToken(): boolean {
  return !!token && token.expiresAt > Date.now() + 60_000
}

declare global {
  interface Window {
    google?: {
      accounts: {
        oauth2: {
          initTokenClient(cfg: {
            client_id: string
            scope: string
            prompt?: string
            login_hint?: string
            include_granted_scopes?: boolean
            callback: (r: { access_token?: string; expires_in?: number; scope?: string; error?: string; error_description?: string }) => void
            error_callback?: (e: { type: string; message?: string }) => void
          }): { requestAccessToken(o?: { prompt?: string; login_hint?: string }): void }
          revoke(token: string, done?: () => void): void
        }
      }
    }
  }
}

let gisLoading: Promise<void> | null = null
function loadGis(): Promise<void> {
  if (window.google?.accounts?.oauth2) return Promise.resolve()
  gisLoading ??= new Promise((resolve, reject) => {
    const s = document.createElement('script')
    s.src = 'https://accounts.google.com/gsi/client'
    s.async = true
    s.onload = () => resolve()
    s.onerror = () => { gisLoading = null; reject(new Error("Couldn't load Google sign-in. Check your connection.")) }
    document.head.appendChild(s)
  })
  return gisLoading
}

/** Opens Google's sign-in popup. Must be called from a click. */
export async function signIn(chooseAccount = false, extraScopes: string[] = []): Promise<void> {
  const id = clientId()
  if (!id) {
    store.setSync({ kind: 'setup', message: 'Google sign-in for the web app is not set up yet.' })
    throw new Error('Google sign-in for the web app is not set up yet.')
  }
  await loadGis()
  await new Promise<void>((resolve, reject) => {
    const client = window.google!.accounts.oauth2.initTokenClient({
      client_id: id,
      scope: [SCOPES, ...extraScopes].join(' '),
      include_granted_scopes: true,
      callback: (r) => {
        if (r.error || !r.access_token) { reject(new Error(r.error_description || r.error || 'Google sign-in failed')); return }
        token = { value: r.access_token, expiresAt: Date.now() + (r.expires_in ?? 3600) * 1000, scopes: (r.scope ?? '').split(' ').filter(Boolean) }
        sessionStorage.setItem('mykeep.token', JSON.stringify(token))
        resolve()
      },
      error_callback: (e) => reject(new Error(e.type === 'popup_closed' ? 'Sign-in was cancelled.' : e.message || e.type)),
    })
    const email = store.getState().account.email
    client.requestAccessToken(chooseAccount || !email ? { prompt: 'select_account' } : { prompt: '', login_hint: email })
  })
  try {
    const info = await api<{ email?: string }>('/oauth2/v3/userinfo')
    await store.setAccount({ email: info.email ?? null, lastSyncedAt: store.getState().account.lastSyncedAt })
  } catch { /* the email is only for display */ }
}

/** True when the current sign-in already allows every one of [scopes]. */
export function hasScopes(scopes: string[]): boolean {
  return hasValidToken() && scopes.every((x) => token!.scopes?.includes(x))
}

/**
 * A token for a Google API beyond Drive sync (Docs export, Tasks, Calendar, contacts). Asks Google
 * for the extra permission the first time, so it must be called from a click.
 */
export async function authorize(scopes: string[]): Promise<string> {
  if (!hasScopes(scopes)) await signIn(false, scopes)
  if (!hasScopes(scopes)) throw new Error('Google didn\'t give MyKeep that permission. Try again and tick the box for it.')
  return token!.value
}

/** Calls a Google API with the signed-in token; [name] is used in error messages. */
export async function googleApi<T>(url: string, init: RequestInit = {}, name = 'Google', as: 'json' | 'text' = 'json'): Promise<T> {
  if (!hasValidToken()) throw new Error('Google sign-in expired. Sign in again.')
  const res = await fetch(url, { ...init, headers: { Authorization: `Bearer ${token!.value}`, ...(init.headers ?? {}) } })
  if (!res.ok) {
    const body = await res.text().catch(() => '')
    if (res.status === 401) { token = null; sessionStorage.removeItem('mykeep.token') }
    if (res.status === 403 && body.includes('SERVICE_DISABLED')) throw new HttpError(403, `The ${name} API isn't turned on for MyKeep's Google Cloud project.`)
    if (res.status === 403 && /insufficient/i.test(body)) throw new HttpError(403, `MyKeep needs permission to use ${name}. Try again and allow access.`)
    throw new HttpError(res.status, res.status === 401 ? 'Google sign-in expired. Sign in again.' : `${name} error ${res.status}`)
  }
  if (res.status === 204) return undefined as T
  return (as === 'text' ? res.text() : res.json()) as Promise<T>
}

export async function signOut() {
  if (token) window.google?.accounts.oauth2.revoke(token.value)
  token = null
  sessionStorage.removeItem('mykeep.token')
  await store.setAccount({ email: null, lastSyncedAt: null })
  store.setSync({ kind: 'disconnected' })
}

class HttpError extends Error {
  constructor(public status: number, message: string) { super(message) }
}

const DRIVE_TIMEOUT_MS = 60_000

async function api<T>(path: string, init: RequestInit = {}, raw = false, timeoutMs = DRIVE_TIMEOUT_MS): Promise<T> {
  if (!hasValidToken()) throw new HttpError(401, 'Google sign-in expired. Sign in again to sync.')
  const ac = new AbortController()
  const timer = window.setTimeout(() => ac.abort(), timeoutMs)
  let res: Response
  try {
    res = await fetch(path.startsWith('http') ? path : API + path, {
      ...init,
      signal: init.signal ?? ac.signal,
      headers: { Authorization: `Bearer ${token!.value}`, ...(init.headers ?? {}) },
    })
  } catch (e) {
    if (ac.signal.aborted) throw new Error('Google Drive sync timed out on this connection. Try again when signal improves.')
    throw e
  } finally {
    clearTimeout(timer)
  }
  if (!res.ok) {
    const body = await res.text().catch(() => '')
    if (res.status === 401) { token = null; sessionStorage.removeItem('mykeep.token') }
    throw new HttpError(res.status, explain(res.status, body))
  }
  if (raw) return res as unknown as T
  if (res.status === 204) return undefined as T
  return res.json() as Promise<T>
}

function explain(status: number, body: string): string {
  if (status === 401) return 'Google sign-in expired. Sign in again to sync.'
  if (status === 403 && body.includes('SERVICE_DISABLED')) return "The Google Drive API isn't turned on for MyKeep's Google Cloud project."
  if (status === 403 && /insufficient/i.test(body)) return 'MyKeep needs permission to use Google Drive. Sign in again and allow access.'
  if (status === 429) return 'Google Drive is busy. Try again in a minute.'
  return `Google Drive error ${status}`
}

interface DriveFile { id: string; name: string; modifiedTime?: string }

async function listFiles(q: string): Promise<DriveFile[]> {
  const out: DriveFile[] = []
  let pageToken = ''
  do {
    const p = new URLSearchParams({ spaces: 'appDataFolder', q, fields: 'nextPageToken,files(id,name,modifiedTime)', pageSize: '1000' })
    if (pageToken) p.set('pageToken', pageToken)
    const r = await api<{ files: DriveFile[]; nextPageToken?: string }>(`/drive/v3/files?${p}`)
    out.push(...r.files)
    pageToken = r.nextPageToken ?? ''
  } while (pageToken)
  return out
}

async function createFile(name: string, content: Blob): Promise<DriveFile> {
  const form = new FormData()
  form.append('metadata', new Blob([JSON.stringify({ name, parents: ['appDataFolder'] })], { type: 'application/json' }))
  form.append('file', content)
  return api<DriveFile>('/upload/drive/v3/files?uploadType=multipart&fields=id,name', { method: 'POST', body: form })
}

async function updateFile(id: string, content: Blob): Promise<void> {
  await api(`/upload/drive/v3/files/${id}?uploadType=media`, { method: 'PATCH', body: content, headers: { 'Content-Type': content.type } })
}

async function download(id: string): Promise<Response> {
  return api<Response>(`/drive/v3/files/${id}?alt=media`, {}, true)
}

export interface SyncHistoryEntry {
  at: number
  status: 'synced' | 'failed'
  durationMs: number
  summary: string
}

const HISTORY_KEY = 'mykeep.syncHistory'
const MAX_HISTORY = 10
const historyListeners = new Set<() => void>()
let historyCache: SyncHistoryEntry[] = (() => {
  try {
    const raw = JSON.parse(localStorage.getItem(HISTORY_KEY) ?? '[]')
    return Array.isArray(raw) ? raw.slice(0, MAX_HISTORY) : []
  } catch { return [] }
})()

export function getSyncHistory(): SyncHistoryEntry[] {
  return historyCache
}

export function subscribeSyncHistory(listener: () => void): () => void {
  historyListeners.add(listener)
  return () => historyListeners.delete(listener)
}

export function clearSyncHistory() {
  historyCache = []
  try { localStorage.removeItem(HISTORY_KEY) } catch { /* ignore storage errors */ }
  historyListeners.forEach((l) => l())
}

function recordSyncHistory(entry: SyncHistoryEntry) {
  historyCache = [entry, ...historyCache].slice(0, MAX_HISTORY)
  try { localStorage.setItem(HISTORY_KEY, JSON.stringify(historyCache)) } catch { /* ignore storage errors */ }
  historyListeners.forEach((l) => l())
}

function formatDuration(ms: number): string {
  return ms < 1000 ? '<1s' : `${(ms / 1000).toFixed(1)}s`
}

let running: Promise<void> | null = null
/** A change arrived while a sync was running: run once more when it ends. */
let again = false

/** Full two-way sync. Safe to call often: overlapping calls share one run, and a call during a run adds one more. */
export function syncNow(): Promise<void> {
  if (running) { again = true; return running }
  running = doSync().finally(() => {
    running = null
    if (again) { again = false; schedule(0) }
  })
  return running
}

async function doSync() {
  if (!hasValidToken()) {
    // Signed in before: Google's web sign-in lasts about an hour, and a new one needs a click.
    if (store.getState().account.email) { store.setConnection({ needsSignIn: true }); return }
    store.setSync(clientId() ? { kind: 'error', message: 'Sign in with Google to sync.' } : { kind: 'setup', message: 'Google sign-in for the web app is not set up yet.' })
    return
  }
  if (!navigator.onLine) { store.setConnection({ online: false }); return }
  store.setConnection({ needsSignIn: false })
  store.setSync({ kind: 'syncing' })
  const startedAt = Date.now()
  try {
    // 1. Pull the shared bundle and merge it (last write wins, deletions win over older edits).
    const existing = (await listFiles(`name = '${BUNDLE_FILE}' and trashed = false`))[0]
    let downloaded = 0
    if (existing) {
      const text = await (await download(existing.id)).text()
      if (text.trim()) {
        const remote = JSON.parse(text) as DriveSyncBundle
        const s = store.getState()
        const m = mergeBundle({ notes: s.stored, tags: s.tags, tombstones: s.tombstones, lastSyncedAt: s.account.lastSyncedAt, device: store.deviceName() }, remote)
        downloaded = m.upserted.length + m.deleted.length
        if (m.conflicts.length) store.toast(m.conflicts.length === 1 ? 'A note was changed here and on another device. Open it to compare.' : `${m.conflicts.length} notes were changed here and on another device. Open them to compare.`)
        await store.applyRemote(m.upserted, m.deleted, m.newTags, m.tombstones)
        if (m.vault && !s.vaultMaterial) await store.setVaultMaterial(m.vault)
        else if (m.vault && s.vaultMaterial && vaultRecoveryIsNewer(m.vault, s.vaultMaterial)) {
          // A recovery kit made on another device: keep this device's PIN copy, take the newer kit.
          await store.setVaultMaterial({ ...s.vaultMaterial, ...recoveryPart(m.vault) })
        }
        sharedLists.mergeFromBundle(remote)
        promptLibrary.mergeFromBundle(remote.promptLibrary)
      }
    }

    // 2. Images, drawings and voice notes travel as their own files.
    const media = await listFiles(`name contains '${MEDIA_PREFIX}' and trashed = false`)
    const remoteMedia = new Map(media.map((f) => [f.name.slice(MEDIA_PREFIX.length), f]))
    const localBlobs = new Set(await db.blobKeys())
    const s = store.getState()
    const wanted = new Set<string>()
    for (const n of s.stored) for (const a of n.attachments) if (a.type !== 'LINK_PREVIEW') wanted.add(a.id)
    let mediaSynced = 0
    for (const id of wanted) {
      if (localBlobs.has(id) && !remoteMedia.has(id)) {
        const blob = await db.getBlob(id)
        if (blob) { await createFile(MEDIA_PREFIX + id, blob); mediaSynced++ }
      } else if (!localBlobs.has(id) && remoteMedia.has(id)) {
        const blob = await (await download(remoteMedia.get(id)!.id)).blob()
        await db.putBlob(id, blob)
        store.blobsArrived()
        mediaSynced++
      }
    }
    // Media no note uses any more, once it is a day old (another device may be mid-sync).
    for (const [id, f] of remoteMedia) {
      if (wanted.has(id)) continue
      if (f.modifiedTime && Date.now() - Date.parse(f.modifiedTime) > 86_400_000) {
        await api(`/drive/v3/files/${f.id}`, { method: 'DELETE' }).catch(() => undefined)
      }
    }

    // 3. Push the merged result.
    const after = store.getState()
    const bundle = buildBundle(after.stored, after.tags, after.vaultMaterial, after.tombstones, {
      ...sharedLists.bundleFields(),
      // Only once the library was edited somewhere; otherwise another device's copy stays as it is.
      ...(promptLibrary.getPromptLibrary().updatedAt ? { promptLibrary: promptLibrary.getPromptLibrary() } : {}),
    })
    const blob = new Blob([JSON.stringify(bundle)], { type: 'application/json' })
    if (existing) await updateFile(existing.id, blob)
    else await createFile(BUNDLE_FILE, blob)

    // 4. Sync the optional end-to-end encrypted AI key file (`mykeep_ai_key.enc.json`), isolated
    // so an error here never blocks or fails note sync.
    try { await syncAiKeyFile() } catch { /* leave pending/cached state intact for next sync */ }

    const at = Date.now()
    const durationMs = Math.max(0, at - startedAt)
    await store.markSynced(new Map(after.stored.map((n) => [n.id, n.updatedAt])))
    await store.setAccount({ email: after.account.email, lastSyncedAt: at })
    lastSyncedRevision = after.revision
    failures = 0
    store.setSync({ kind: 'synced', at, uploaded: after.stored.length, downloaded })
    const mediaNote = mediaSynced ? `, ${mediaSynced} attachment${mediaSynced === 1 ? '' : 's'}` : ''
    recordSyncHistory({
      at,
      status: 'synced',
      durationMs,
      summary: `Uploaded ${after.stored.length} notes, pulled ${downloaded} updates${mediaNote} (${formatDuration(durationMs)})`,
    })
    void sharedLists.syncAll(false, openNoteId())
    void import('./googleExtras').then(async (x) => { await x.backupIfDue(); await x.verifyBackupIfDue() })
  } catch (e) {
    const message = e instanceof Error ? e.message : String(e)
    const at = Date.now()
    const durationMs = Math.max(0, at - startedAt)
    store.setSync({ kind: 'error', message })
    recordSyncHistory({
      at,
      status: 'failed',
      durationMs,
      summary: `${message} (${formatDuration(durationMs)})`,
    })
    if (!hasValidToken()) { store.setConnection({ needsSignIn: !!store.getState().account.email }); return }
    // Offline, Drive busy or a network hiccup: try again after a growing wait (5s, 10s… 5 min).
    failures++
    schedule(retryDelayMs(failures))
  }
}

/** The note open in the editor: its shared list waits until it's closed, like Android's EDIT mode. */
const openNoteId = () => new URLSearchParams(location.hash.split('?')[1] ?? '').get('note')

let lastSyncedRevision = -1
let failures = 0
let timer: number | undefined

/** Runs a sync after [waitMs]; a later call replaces a wait that hasn't ended. */
function schedule(waitMs: number) {
  clearTimeout(timer)
  timer = window.setTimeout(() => { if (hasValidToken()) void syncNow() }, waitMs)
}

/** Unsynced changes on this device (notes not yet in Drive). */
export function pendingCount(s: store.State = store.getState()): number {
  return s.stored.reduce((k, n) => k + (n.dirty ? 1 : 0), 0)
}

/** Synced, syncing, waiting, offline… for the sync button and the sync screen. */
export function overviewOf(s: store.State) {
  return syncOverview({
    connected: !!s.account.email || hasValidToken(),
    syncing: s.sync.kind === 'syncing',
    online: s.online,
    pending: pendingCount(s),
    failed: s.sync.kind === 'error',
    needsSignIn: s.needsSignIn,
  })
}

export const OVERVIEW_ICON: Record<ReturnType<typeof syncOverview>['state'], string> = {
  off: 'cloud', synced: 'cloud_done', syncing: 'sync', pending: 'cloud_upload', offline: 'cloud_off', failed: 'sync_problem', signin: 'sync_problem',
}

// ---------------- Opt-in Encrypted AI Key Sync (`mykeep_ai_key.enc.json`) ----------------

/**
 * Pulls/pushes/deletes the separate end-to-end encrypted AI key file in Drive `appDataFolder`.
 * Never touches `mykeep_vault.json` and never overwrites a newer remote envelope without user action.
 */
export async function syncAiKeyFile(): Promise<void> {
  if (!hasValidToken() || !navigator.onLine) return
  const files = await listFiles(`name = '${aiKeySync.AI_KEY_SYNC_FILE}' and trashed = false`)
  const state = aiKeySync.getSyncState()

  if (state.pendingDeleteRemote) {
    for (const f of files) {
      await api(`/drive/v3/files/${f.id}`, { method: 'DELETE' })
    }
    aiKeySync.markRemoteDeleted()
    return
  }

  let remoteEnv: aiKeySync.AiKeySyncEnvelope | null = null
  const primaryFile = files[0]
  if (primaryFile) {
    const raw = await (await download(primaryFile.id)).text()
    remoteEnv = aiKeySync.parseEnvelope(raw)
  }

  if (state.pendingUpload) {
    const pending = state.pendingUpload
    if (!remoteEnv || pending.updatedAt >= remoteEnv.updatedAt) {
      const body = new Blob([JSON.stringify(pending)], { type: 'application/json' })
      if (primaryFile) await updateFile(primaryFile.id, body)
      else await createFile(aiKeySync.AI_KEY_SYNC_FILE, body)
      aiKeySync.markSyncUploaded(pending)
      return
    }
    // A newer envelope arrived from another device: surface it instead of silently overwriting.
    aiKeySync.setRemoteEnvelope(remoteEnv)
    return
  }

  aiKeySync.setRemoteEnvelope(remoteEnv)
}

/**
 * Seals the currently unlocked AI key (+ backup key, model, efforts, Serper key) with Argon2id +
 * AES-256-GCM and uploads `mykeep_ai_key.enc.json` to Google Drive (or queues it until next sync).
 */
export async function uploadCurrentAiKey(passphrase?: string): Promise<{ ok: boolean; queued?: boolean; error?: string }> {
  const snap = aiVault.snapshotForSync()
  if (!snap) return { ok: false, error: 'Unlock your AI key first.' }
  const pw = passphrase ?? aiVault.getSessionPassphrase() ?? ''
  if (pw.length < aiKeySync.MIN_SYNC_PASSPHRASE) {
    return { ok: false, error: `Use at least ${aiKeySync.MIN_SYNC_PASSPHRASE} characters for your AI sync passphrase.` }
  }
  try {
    const serper = getGoogleImagesKey()
    const nextUpdatedAt = Math.max(Date.now(), (aiKeySync.getSyncState().remoteEnvelope?.updatedAt ?? 0) + 1)
    const env = await aiKeySync.sealSyncEnvelope(
      { ...snap, serperKey: serper || null },
      pw,
      store.deviceName(),
      undefined,
      nextUpdatedAt,
    )
    aiKeySync.stageSyncUpload(env)
    if (hasValidToken() && navigator.onLine) {
      await syncAiKeyFile()
      return { ok: true, queued: false }
    }
    return { ok: true, queued: true }
  } catch (e) {
    return { ok: false, error: e instanceof Error ? e.message : "Couldn't encrypt AI key for sync." }
  }
}

/** Turns off encrypted AI key sync and removes `mykeep_ai_key.enc.json` from Google Drive. */
export async function deleteSyncedAiKeyFromDrive(): Promise<{ ok: boolean; queued?: boolean; error?: string }> {
  aiKeySync.stageRemoteDelete()
  if (hasValidToken() && navigator.onLine) {
    try {
      await syncAiKeyFile()
      return { ok: true, queued: false }
    } catch (e) {
      return { ok: false, error: e instanceof Error ? e.message : "Couldn't delete synced AI key from Google Drive." }
    }
  }
  return { ok: true, queued: true }
}

// Auto-re-seal & push when model, effort, backup key, or Serper key changes while unlocked & sync-enabled.
aiVault.setOnSyncableChange(() => {
  if (!aiKeySync.getSyncState().syncEnabled) return
  if (!aiVault.isUnlocked()) return
  const pw = aiVault.getSessionPassphrase()
  if (!pw || pw.length < aiKeySync.MIN_SYNC_PASSPHRASE) return
  void uploadCurrentAiKey(pw)
})

/** Signs in again from a click (Google needs one) and syncs what's waiting. */
export async function resumeSync(): Promise<void> {
  await signIn(false)
  store.setConnection({ needsSignIn: false })
  await syncNow()
}

/**
 * User-triggered Google Drive sync (from pull-to-sync or top-right cloud icon):
 * - Offline -> friendly toast without failing loudly.
 * - Signed in with valid token -> runs syncNow() and toasts completion/errors.
 * - Signed in with expired 1-hour token -> attempts resumeSync() (or prompts Sign in).
 * - Signed out -> toasts "Sign in to Google Drive to sync" with 1-tap Sync shortcut.
 */
export async function triggerManualSync(
  opts: { onOpenSync?: () => void } = {},
): Promise<'synced' | 'offline' | 'signin' | 'error'> {
  const openSync = opts.onOpenSync ?? (() => { location.hash = '#/sync' })
  if (typeof navigator !== 'undefined' && !navigator.onLine) {
    store.setConnection({ online: false })
    store.toast("You're offline. Changes will sync when back online.")
    return 'offline'
  }
  const s0 = store.getState()
  if (!hasValidToken()) {
    if (!s0.account.email) {
      store.toast('Sign in to Google Drive to sync', { label: 'Sync', run: openSync })
      return 'signin'
    }
    try {
      await resumeSync()
    } catch {
      store.toast('Google Drive session expired — sign in to sync', { label: 'Sign in', run: openSync })
      return 'signin'
    }
  } else {
    await syncNow()
  }
  const s = store.getState()
  if (s.sync.kind === 'synced') {
    const pulled = s.sync.downloaded ? ` (${s.sync.downloaded} pulled)` : ''
    store.toast(`Synced ${s.sync.uploaded} notes${pulled}`)
    return 'synced'
  }
  if (s.needsSignIn) {
    store.toast('Google Drive session expired — sign in to sync', { label: 'Sign in', run: openSync })
    return 'signin'
  }
  if (s.sync.kind === 'error') {
    store.toast(s.sync.message, { label: 'Sync', run: openSync })
    return 'error'
  }
  return 'synced'
}

/**
 * Keeps notes in step with Drive on its own: a few seconds after each change, when the tab comes
 * back or the window gets focus, every 2 minutes while it's visible, as soon as the browser is back
 * online, and with growing waits after a failed sync. Same rules as Android's DriveAutoSync.
 */
export function startAutoSync() {
  let listTimer: number | undefined
  let seenRevision = store.getState().revision
  store.subscribe(() => {
    const s = store.getState()
    if (s.revision === seenRevision) return
    seenRevision = s.revision
    // Push edits to live shared lists soon after they're made (not while the note is open).
    clearTimeout(listTimer)
    listTimer = window.setTimeout(() => void sharedLists.syncAll(true, openNoteId()), 1500)
    if (s.revision === lastSyncedRevision) return
    if (!hasValidToken()) { if (s.account.email) store.setConnection({ needsSignIn: true }); return }
    if (running) { again = true; return }
    schedule(AUTO_SYNC.editDelayMs)
  })
  // Prompt library edits travel in the same bundle.
  promptLibrary.onLocalEdit(() => {
    if (!hasValidToken()) return
    if (running) { again = true; return }
    schedule(AUTO_SYNC.editDelayMs)
  })
  const pull = () => {
    store.setConnection({ online: navigator.onLine })
    if (hasValidToken()) void syncNow()
    else if (store.getState().account.email) store.setConnection({ needsSignIn: true })
  }
  setInterval(() => { if (document.visibilityState === 'visible') pull() }, AUTO_SYNC.foregroundPullMs)
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') pull() })
  let lastFocusPull = 0
  window.addEventListener('focus', () => {
    // Switching back from another window; skip if a pull just ran from the tab becoming visible.
    if (Date.now() - lastFocusPull < 5_000) return
    lastFocusPull = Date.now()
    pull()
  })
  window.addEventListener('online', () => {
    store.setConnection({ online: true })
    failures = 0
    pull()
  })
  window.addEventListener('offline', () => store.setConnection({ online: false }))
  pull()
}
