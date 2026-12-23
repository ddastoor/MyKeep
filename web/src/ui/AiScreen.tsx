// AI assistant (bring your own key). Without a key this screen is the one place that offers to
// add one; nothing else in the app shows AI. With a key: a chat that can search, create, change,
// tag, remind and organise notes in any language, with the notes it used shown as cards and an
// Undo for everything each answer changed. Same screen on Android (AiAssistantScreen.kt).
import { useCallback, useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore } from 'react'
import { createPortal } from 'react-dom'
import * as store from '../store'
import * as vault from '../ai/keyVault'
import * as keySync from '../ai/keySync'
import * as drive from '../sync/drive'
import { AiUsageBadge, AiUsageSettings } from './AiUsageMeter'
import { PROVIDERS, providerInfo, testKey, type AiImage, type AiMessage, type ProviderId } from '../ai/providers'
import { journalQuestion, needsCompletion, runTurn, speakable, STARTER_PROMPTS } from '../ai/agent'
import { resolveLibrary, usePromptLibrary } from '../ai/promptLibrary'
import { PromptLibraryEditor } from './PromptLibraryEditor'
import { effectiveEffort, fetchEffort, staticEffort, type EffortInfo } from '../ai/effort'
import { undoEffects, type Approval, type TurnEffects } from '../ai/tools'
import { ACTIONS, byUse, contextGroups, notePresetUse, searchPresets } from '../ai/actions'
import { addWishes, clearWishes, removeWish, subscribeWishes, wishes } from '../ai/wishList'
import { storePort, storePortWithLocked } from '../ai/storePort'
import { PinDialog } from './VaultScreens'
import { isPrivate, sortedChecklist } from '../model'
import { Icon } from './Icon'
import { Markdown } from './Markdown'
import { ConfirmDialog, Dialog, openNote } from './common'
import { CameraDialog, canUseCamera, prepareImage } from './media'
import { AiToolsDialog } from './AiToolsDialog'

// ---------------- Chat state (memory only; wiped when the key locks) ----------------
export type ChatEntry =
  | { id: number; kind: 'user'; text: string; images: number }
  | { id: number; kind: 'ai'; text: string; effects: TurnEffects; undone?: boolean; answeredBy?: string; busyModel?: string; usedBackupKey?: boolean; retry?: Retry }
  | { id: number; kind: 'error'; text: string; retry?: Retry }
/** What to send again when the user taps Retry under a reply that didn't finish. */
interface Retry { text: string; context: { noteId: string; title: string } | null }
/** A change or plan waiting for the user's Apply or Cancel. */
interface Pending { approval: Approval; resolve: (ok: boolean) => void }
interface Chat {
  history: AiMessage[]; entries: ChatEntry[]; busy: string | null; pending?: Pending | null
  /** "Include locked notes": off by default, for this chat only. */
  includeLocked?: boolean
  /** Notes ticked under replies; the next message acts on them ("summarise these"). */
  selected?: string[]
}
let chat: Chat = { history: [], entries: [], busy: null }
const chatListeners = new Set<() => void>()
let nextId = 1
function setChat(patch: Partial<Chat>) { chat = { ...chat, ...patch }; chatListeners.forEach((l) => l()) }
function useChat(): Chat { return useSyncExternalStore((l) => { chatListeners.add(l); return () => chatListeners.delete(l) }, () => chat) }
export function clearChat() { answer(false); setChat({ history: [], entries: [], busy: null, includeLocked: false, selected: [] }) }
function toggleSelected(ids: string[], on: boolean) {
  const cur = chat.selected ?? []
  setChat({ selected: on ? [...cur, ...ids.filter((id) => !cur.includes(id))] : cur.filter((id) => !ids.includes(id)) })
}
/** Quick follow-ups offered while notes are selected; the same on Android. */
export const SELECTION_PROMPTS = ['Summarise these into one note', 'Merge these into one note', 'Make one checklist from these']
/** Answers the approval card, if one is showing. */
function answer(ok: boolean) {
  const p = chat.pending
  if (!p) return
  setChat({ pending: null })
  p.resolve(ok)
}
function askApproval(approval: Approval): Promise<boolean> {
  return new Promise((resolve) => setChat({ pending: { approval, resolve } }))
}
vault.subscribe(() => { if (!vault.isUnlocked() && chat.entries.length) clearChat() })

let controller: AbortController | null = null
/** Context for "this note" when the assistant is opened from a note. */
let pendingContext: { noteId: string; title: string } | null = null
let pendingPrompt = ''
/** Opens the assistant with [prompt] typed in, ready to send (search bar "Ask AI" rows). */
export function openAiWith(prompt: string) {
  pendingContext = null
  pendingPrompt = prompt
  location.hash = '#/ai'
}
export function askAiAbout(noteId: string, title: string, prompt = '') {
  pendingContext = { noteId, title }
  pendingPrompt = prompt
  location.hash = '#/ai'
}

export async function blobToAiImage(blob: Blob): Promise<AiImage> {
  const small = await prepareImage(blob)
  const buf = new Uint8Array(await small.arrayBuffer())
  let bin = ''
  for (let i = 0; i < buf.length; i += 0x8000) bin += String.fromCharCode(...buf.subarray(i, i + 0x8000))
  return { mimeType: small.type || 'image/jpeg', base64: btoa(bin) }
}

async function send(text: string, images: AiImage[], context: { noteId: string; title: string } | null) {
  const cfg = vault.config()
  if (!cfg || chat.busy) return
  const picked = (chat.selected ?? []).map((id) => store.getState().stored.find((n) => n.id === id)).filter((n): n is NonNullable<typeof n> => !!n)
  const selected = picked.map((n) => ({ noteId: n.id, title: isPrivate(n) ? '' : n.title.trim() }))
  const userEntry: ChatEntry = { id: nextId++, kind: 'user', text: selected.length ? `${text} · ${selected.length} selected note${selected.length > 1 ? 's' : ''}` : text, images: images.length }
  setChat({ entries: [...chat.entries, userEntry], busy: 'Thinking…', selected: [] })
  controller = new AbortController()
  try {
    const r = await runTurn(cfg, chat.history, text, chat.includeLocked ? storePortWithLocked : storePort, {
      images, signal: controller.signal, context: context ?? undefined, selected,
      onStep: (label) => setChat({ busy: label }),
      confirm: askApproval,
    })
    addWishes(r.effects.wishes, text)
    // Keep the conversation short enough to stay cheap: the last 30 messages. A turn that didn't
    // finish is left out, so Retry starts it afresh.
    const history = (r.incomplete ? chat.history : [...chat.history, ...r.messages]).slice(-30)
    while (history.length && history[0].role !== 'user') history.shift()
    const reply = r.reply || (r.effects.actions.length ? 'Done.' : r.effects.sources.length ? 'Here they are.' : '…')
    setChat({ history, entries: [...chat.entries, { id: nextId++, kind: 'ai', text: reply, effects: r.effects, ...(r.answeredBy ? { answeredBy: r.answeredBy, busyModel: cfg.model } : {}), ...(r.usedBackupKey ? { usedBackupKey: true } : {}), ...(r.incomplete ? { retry: { text, context } } : {}) }], busy: null })
    if (r.effects.open) openNote(r.effects.open)
    else if (r.effects.capture) window.dispatchEvent(new CustomEvent('mykeep:capture', { detail: { action: r.effects.capture } }))
    else if (r.effects.colorFilter !== undefined) location.hash = r.effects.colorFilter ? `#/notes?color=${encodeURIComponent(r.effects.colorFilter)}` : '#/notes?color='
    else if (r.effects.screen) location.hash = `#/${r.effects.screen === 'shared_lists' ? 'shared' : r.effects.screen}`
  } catch (e) {
    const err = e as Error
    const stopped = err.name === 'AbortError'
    setChat({ entries: [...chat.entries, { id: nextId++, kind: 'error', text: stopped ? 'Stopped.' : err.message, ...(stopped ? {} : { retry: { text, context } }) }], busy: null })
  } finally {
    controller = null
  }
}

// ---------------- Screen ----------------
export function AiScreen() {
  const ai = vault.useAiState()
  const syncState = keySync.useAiKeySyncState()
  const [settings, setSettings] = useState(false)
  const [tools, setTools] = useState(false)
  if (!ai.sealed) return <AiSetup />
  const newerRemote = keySync.hasNewerRemote(syncState, true) ? syncState.remoteEnvelope : null
  return (
    <div data-testid="ai-screen" className="ai-screen">
      <div className="row ai-head" style={{ alignItems: 'center', gap: 8 }}>
        <h1 className="page-title" style={{ flex: 1 }}>AI assistant</h1>
        <AiUsageBadge />
        {ai.unlocked && <button type="button" className="btn tonal" title="AI tools: digest, plan my day, tidy-up, expenses, smart search…" data-testid="ai-tools" onClick={() => setTools(true)}><Icon name="dashboard" size={18} />AI tools</button>}
        {ai.unlocked && <button type="button" className="icon-btn" aria-label="Lock the AI key" title="Lock" data-testid="ai-lock" onClick={() => vault.lock()}><Icon name="lock" /></button>}
        <button type="button" className="icon-btn" aria-label="AI settings" title="AI settings" data-testid="ai-settings" onClick={() => setSettings(true)}><Icon name="settings" /></button>
      </div>
      {newerRemote && <AiSyncUnlockCard envelope={newerRemote} mode="update" />}
      {ai.unlocked ? <AiChat /> : <AiUnlock />}
      {settings && <AiSettingsDialog onClose={() => setSettings(false)} />}
      {tools && <AiToolsDialog onClose={() => setTools(false)} />}
    </div>
  )
}

/**
 * Unlocks an end-to-end encrypted AI key pulled from Google Drive (`mykeep_ai_key.enc.json`),
 * either on a fresh browser (`mode="import"`) or when another device uploaded a newer key (`mode="update"`).
 */
export function AiSyncUnlockCard({
  envelope,
  mode,
  compact = false,
  onDone,
}: {
  envelope: keySync.AiKeySyncEnvelope
  mode: 'import' | 'update'
  compact?: boolean
  onDone?: () => void
}) {
  const [pw, setPw] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [confirmRemove, setConfirmRemove] = useState(false)
  const pInfo = providerInfo(envelope.provider)
  const when = new Date(envelope.updatedAt).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })
  const sourceLine = envelope.updatedBy ? `${pInfo.name} · synced from ${envelope.updatedBy} (${when})` : `${pInfo.name} · synced ${when}`

  const submit = async () => {
    if (!pw || busy) return
    setBusy(true)
    setError('')
    try {
      const payload = await keySync.openSyncEnvelope(envelope, pw)
      if (!payload) {
        setError('Wrong AI sync passphrase. Try again, or set up your key again to overwrite the synced copy.')
        return
      }
      await vault.importFromSyncPayload(payload, pw)
      keySync.markImportedRemote(envelope)
      setPw('')
      store.toast(mode === 'import' ? `${pInfo.name} key unlocked and synced to this browser` : `Updated ${pInfo.name} key from Google Drive`)
      onDone?.()
    } finally {
      setBusy(false)
    }
  }

  const removeRemote = async () => {
    setConfirmRemove(false)
    const r = await drive.deleteSyncedAiKeyFromDrive()
    if (r.ok) store.toast(r.queued ? 'Queued removal of synced AI key from Google Drive' : 'Synced AI key removed from Google Drive')
    else store.toast(r.error || "Couldn't remove synced AI key")
  }

  return (
    <form
      className={compact ? '' : 'panel'}
      style={{ marginBottom: compact ? 8 : 16 }}
      data-testid={mode === 'import' ? 'ai-sync-import' : 'ai-sync-update-banner'}
      onSubmit={(e) => { e.preventDefault(); void submit() }}
    >
      <div className="row" style={{ alignItems: 'center', gap: 6, marginBottom: 4 }}>
        <Icon name="cloud_done" size={18} />
        <strong>{mode === 'import' ? 'Unlock your synced AI key' : 'Newer synced AI key available'}</strong>
      </div>
      <p className="muted small" style={{ margin: '0 0 10px' }}>
        {sourceLine}. Enter your AI sync passphrase to decrypt and {mode === 'import' ? 'enable AI on this browser' : 'apply the updated key'}.
      </p>
      <div className="row" style={{ gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
        <input
          className="input"
          type="password"
          style={{ flex: '1 1 200px' }}
          placeholder="AI sync passphrase"
          aria-label="AI sync passphrase"
          autoComplete="current-password"
          value={pw}
          onChange={(e) => { setPw(e.target.value); setError('') }}
          data-testid={mode === 'import' ? 'ai-sync-import-password' : 'ai-sync-update-password'}
        />
        <button
          type="submit"
          className="btn primary"
          disabled={!pw || busy}
          data-testid={mode === 'import' ? 'ai-sync-import-submit' : 'ai-sync-update-submit'}
        >
          {busy ? 'Unlocking…' : mode === 'import' ? 'Unlock & import' : 'Unlock & apply'}
        </button>
        {mode === 'update' && (
          <button
            type="button"
            className="btn text"
            data-testid="ai-sync-update-dismiss"
            onClick={() => keySync.dismissRemoteEnvelope(envelope.updatedAt)}
          >
            Dismiss
          </button>
        )}
      </div>
      {error && <p className="error-text small" role="alert" style={{ margin: '8px 0 0' }}>{error}</p>}
      {mode === 'import' && (
        <div className="row" style={{ marginTop: 8, justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 6 }}>
          <span className="muted small">End-to-end encrypted (Argon2id + AES-256-GCM) in your Google Drive AppData.</span>
          <button type="button" className="btn text sm" data-testid="ai-sync-import-delete" onClick={() => setConfirmRemove(true)}>
            Forgot passphrase? Delete synced copy
          </button>
        </div>
      )}
      {confirmRemove && (
        <ConfirmDialog
          title="Delete synced AI key from Google Drive?"
          message="This removes the encrypted AI key file from Google Drive. Devices that already have a local key aren't affected, and you can paste your API key below to set up a new passphrase."
          confirmLabel="Delete from Drive"
          danger
          onConfirm={() => void removeRemote()}
          onClose={() => setConfirmRemove(false)}
        />
      )}
    </form>
  )
}

export function AiUnlock({ compact }: { compact?: boolean }) {
  const ai = vault.useAiState()
  const [pw, setPw] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const submit = async () => {
    setBusy(true)
    const ok = await vault.unlock(pw)
    setBusy(false)
    if (!ok) { setError('Wrong password.'); return }
    setPw('')
  }
  return (
    <form className={compact ? '' : 'panel'} style={{ marginTop: compact ? 0 : 16, maxWidth: 520 }} data-testid="ai-unlock" onSubmit={(e) => { e.preventDefault(); void submit() }}>
      <p style={{ marginTop: 0 }}><Icon name="lock" size={18} /> Your {ai.sealed ? providerInfo(ai.sealed.provider).name : 'AI'} key is locked. Enter your AI password to use it.</p>
      <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
        <input className="input" type="password" autoFocus style={{ flex: '1 1 200px' }} value={pw} onChange={(e) => { setPw(e.target.value); setError('') }} aria-label="AI password" data-testid="ai-password" autoComplete="current-password" />
        <button type="submit" className="btn primary" disabled={!pw || busy} data-testid="ai-unlock-submit">{busy ? 'Unlocking…' : 'Unlock'}</button>
      </div>
      {error && <p className="error-text" role="alert">{error}</p>}
      <p className="muted" style={{ fontSize: 13, marginBottom: 0 }}>It locks again after {ai.prefs.idleMinutes} minutes without use. Forgot the password? Delete the key in AI settings and add it again.</p>
    </form>
  )
}

// ---------------- Setup ----------------
export function AiSetup({ onDone }: { onDone?: () => void }) {
  const syncState = keySync.useAiKeySyncState()
  const [provider, setProvider] = useState<ProviderId>('gemini')
  const info = providerInfo(provider)
  const [key, setKey] = useState('')
  const [model, setModel] = useState(info.defaultModel)
  const [models, setModels] = useState<string[]>([])
  const [pw, setPw] = useState('')
  const [pw2, setPw2] = useState('')
  const [syncOptIn, setSyncOptIn] = useState(() => syncState.syncEnabled)
  const [test, setTest] = useState<null | { ok: boolean; text: string }>(null)
  const [busy, setBusy] = useState(false)
  useEffect(() => { setModel(providerInfo(provider).defaultModel); setModels([]); setTest(null) }, [provider])

  const runTest = async () => {
    setBusy(true)
    const r = await testKey(provider, key.trim())
    setBusy(false)
    if (r.ok) {
      setModels(r.models)
      setTest({ ok: true, text: `The key works.${r.models.length ? ` ${r.models.length} models available.` : ''}` })
    } else setTest({ ok: false, text: r.reason })
    return r.ok
  }
  const minPw = syncOptIn ? keySync.MIN_SYNC_PASSPHRASE : 6
  const pwError = pw && pw.length < minPw
    ? `Use at least ${minPw} characters${syncOptIn ? ' when syncing across devices' : ''}.`
    : pw2 && pw !== pw2
      ? "The passwords don't match."
      : ''
  const canSave = key.trim().length > 10 && pw.length >= minPw && pw === pw2 && !busy
  const save = async () => {
    if (!test?.ok && !(await runTest())) return
    await vault.saveKey(provider, model, key, pw)
    if (models.length) vault.setModelList(provider, models)
    let toastMsg = 'AI key saved and locked with your password'
    if (syncOptIn) {
      const r = await drive.uploadCurrentAiKey(pw)
      toastMsg = r.ok
        ? (r.queued ? 'AI key saved — encrypted copy queued for next Google Drive sync' : 'AI key saved and synced (end-to-end encrypted)')
        : `AI key saved locally (sync failed: ${r.error})`
    }
    setKey(''); setPw(''); setPw2('')
    store.toast(toastMsg)
    onDone?.()
  }

  const importable = !onDone && keySync.hasImportableRemote(syncState, false) ? syncState.remoteEnvelope : null

  return (
    <div data-testid="ai-setup" style={{ maxWidth: 640 }}>
      {!onDone && <>
        <h1 className="page-title">{importable ? 'AI assistant' : 'Add an AI key'}</h1>
        <p className="page-sub muted">MyKeep's AI features are optional. Bring your own key from Google, OpenAI or Anthropic and you get an assistant that understands requests in any language: it finds notes, answers questions about them, writes lists, sets reminders, tags and tidies up. Inside a note, ✨ summarises, translates, fixes grammar, pulls out to-dos and reads text from photos.</p>
      </>}
      {importable && (
        <>
          <AiSyncUnlockCard envelope={importable} mode="import" onDone={onDone} />
          <p className="muted small" style={{ margin: '0 0 10px' }}>Or add a different key below:</p>
        </>
      )}
      <form className="panel" onSubmit={(e) => { e.preventDefault(); if (canSave) void save() }}>
        <label className="field"><span>Service</span>
          <select className="input" value={provider} onChange={(e) => setProvider(e.target.value as ProviderId)} data-testid="ai-provider">
            {PROVIDERS.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
          </select>
        </label>
        <p style={{ margin: '4px 0 12px' }}>
          <a className="btn tonal" href={info.keyUrl} target="_blank" rel="noopener noreferrer" data-testid="ai-get-key">
            <Icon name="key" size={18} />{provider === 'gemini' ? 'Get a free key' : 'Get a key'}
          </a>
          <span className="muted" style={{ marginLeft: 8, fontSize: 13 }}>{provider === 'gemini' ? 'Sign in to Google AI Studio and tap Create API key. It\'s free.' : 'Paid by use on your own account.'}</span>
        </p>
        <label className="field"><span>API key</span>
          <input className="input" type="password" autoComplete="off" spellCheck={false} placeholder={info.keyHint} value={key} onChange={(e) => { setKey(e.target.value); setTest(null) }} data-testid="ai-key" />
        </label>
        <label className="field"><span>Model</span>
          <input className="input" list="ai-models" value={model} onChange={(e) => setModel(e.target.value)} data-testid="ai-model" />
          <datalist id="ai-models">{[...new Set([...info.models, ...models])].map((m) => <option key={m} value={m} />)}</datalist>
        </label>
        <div className="row ai-setup-test" style={{ gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
          <button type="button" className="btn" disabled={key.trim().length < 10 || busy} onClick={() => void runTest()} data-testid="ai-test">{busy ? 'Checking…' : 'Test key'}</button>
          {test && <span className={test.ok ? '' : 'error-text'} role="status" data-testid="ai-test-result">{test.ok ? '✓ ' : ''}{test.text}</span>}
        </div>
        <h3 className="section-label">Protect the key</h3>
        <p className="muted" style={{ marginTop: 0, fontSize: 14 }}>The key is encrypted with this password (Argon2id + AES-256-GCM) and locks itself after a while without use. By default it stays only in this browser. On your phone, MyKeep uses your fingerprint or screen lock.</p>
        <label className="field"><span>AI password</span><input className="input" type="password" autoComplete="new-password" value={pw} onChange={(e) => setPw(e.target.value)} data-testid="ai-new-password" /></label>
        <label className="field"><span>Repeat it</span><input className="input" type="password" autoComplete="new-password" value={pw2} onChange={(e) => setPw2(e.target.value)} data-testid="ai-new-password2" /></label>
        <label className="row" style={{ gap: 8, alignItems: 'flex-start', margin: '10px 0 4px', cursor: 'pointer' }}>
          <input type="checkbox" checked={syncOptIn} onChange={(e) => setSyncOptIn(e.target.checked)} data-testid="ai-sync-optin" style={{ marginTop: 3 }} />
          <span style={{ fontSize: 14 }}>
            <strong>Sync AI key across my devices (end-to-end encrypted)</strong>
            <span className="muted small" style={{ display: 'block', marginTop: 2 }}>
              Optional. Encrypts your AI key, backup key, model, effort settings &amp; Google Images key with this password (8+ chars) into a separate file in your private Google Drive AppData folder — never in notes or exports.
            </span>
          </span>
        </label>
        {pwError && <p className="error-text">{pwError}</p>}
        {provider === 'gemini' && (
          <p className="notice" style={{ fontSize: 13 }}><Icon name="info" size={16} /> With a free Gemini key, Google may use what you send to improve its products. Use a paid (billing-enabled) key if your notes are sensitive. Locked notes are never sent.</p>
        )}
        <div className="row" style={{ gap: 8, justifyContent: 'flex-end' }}>
          {onDone && <button type="button" className="btn text" onClick={onDone}>Cancel</button>}
          <button type="submit" className="btn primary" disabled={!canSave} data-testid="ai-save">Save key</button>
        </div>
      </form>
    </div>
  )
}

// ---------------- Settings ----------------
function AiKeySyncSettingsSection() {
  const ai = vault.useAiState()
  const syncState = keySync.useAiKeySyncState()
  const [askPass, setAskPass] = useState(false)
  const [pw, setPw] = useState('')
  const [pw2, setPw2] = useState('')
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState('')
  const [confirmRemoveDrive, setConfirmRemoveDrive] = useState(false)

  const newerRemote = keySync.hasNewerRemote(syncState, true) ? syncState.remoteEnvelope : null
  const sessionPw = vault.getSessionPassphrase()
  const canQuickPush = ai.unlocked && sessionPw != null && sessionPw.length >= keySync.MIN_SYNC_PASSPHRASE

  const pushWithPass = async (pass: string) => {
    setBusy(true)
    setErr('')
    const r = await drive.uploadCurrentAiKey(pass)
    setBusy(false)
    if (!r.ok) { setErr(r.error || "Couldn't encrypt AI key for sync."); return }
    setAskPass(false); setPw(''); setPw2('')
    store.toast(r.queued ? 'Encrypted AI key queued — will upload on next Google Drive sync' : 'Synced encrypted AI key to Google Drive')
  }

  const handleEnableOrPush = () => {
    setErr('')
    if (!ai.unlocked) { setErr('Unlock your AI key first, then enable encrypted sync.'); return }
    if (canQuickPush) void pushWithPass(sessionPw!)
    else setAskPass(true)
  }

  const removeFromDrive = async () => {
    setConfirmRemoveDrive(false)
    setBusy(true)
    const r = await drive.deleteSyncedAiKeyFromDrive()
    setBusy(false)
    if (r.ok) store.toast(r.queued ? 'Queued removal of synced AI key from Google Drive' : 'Turned off sync and removed AI key from Google Drive')
    else setErr(r.error || "Couldn't remove synced key from Google Drive.")
  }

  const statusText = syncState.pendingDeleteRemote
    ? 'Queued removal from Google Drive on your next sync.'
    : syncState.syncEnabled
      ? syncState.pendingUpload
        ? 'On · encrypted update queued (will upload on your next Google Drive sync).'
        : syncState.lastSyncedAt > 0
          ? `On · end-to-end encrypted in Google Drive (synced ${new Date(syncState.lastSyncedAt).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}).`
          : 'On · end-to-end encrypted in Google Drive.'
      : 'Off · kept in this browser only.'

  return (
    <div style={{ margin: '12px 0' }} data-testid="ai-sync-settings">
      <h3 className="section-label">Encrypted AI key sync</h3>
      <p className="muted small" style={{ marginTop: 0 }}>{statusText}</p>
      {newerRemote && <AiSyncUnlockCard envelope={newerRemote} mode="update" compact />}
      {!askPass ? (
        <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
          {!syncState.syncEnabled ? (
            <button type="button" className="btn tonal sm" disabled={busy} data-testid="ai-sync-enable" onClick={handleEnableOrPush}>
              <Icon name="cloud_upload" size={16} />{busy ? 'Syncing…' : 'Enable encrypted sync'}
            </button>
          ) : (
            <>
              <button type="button" className="btn sm" disabled={busy} data-testid="ai-sync-push" onClick={handleEnableOrPush}>
                <Icon name="sync" size={16} />{busy ? 'Syncing…' : 'Push latest to Drive'}
              </button>
              <button type="button" className="btn text sm" disabled={busy} data-testid="ai-sync-remove-drive" onClick={() => setConfirmRemoveDrive(true)}>
                Turn off &amp; remove from Drive
              </button>
            </>
          )}
        </div>
      ) : (
        <div className="panel" style={{ marginTop: 8, padding: 12 }}>
          <p className="muted small" style={{ marginTop: 0 }}>Choose an AI sync passphrase (at least {keySync.MIN_SYNC_PASSPHRASE} characters) to encrypt your key, backup key, model, effort settings &amp; Google Images key before uploading to Google Drive.</p>
          <label className="field"><span>AI sync passphrase</span>
            <input className="input" type="password" autoComplete="new-password" value={pw} onChange={(e) => { setPw(e.target.value); setErr('') }} data-testid="ai-sync-passphrase" />
          </label>
          <label className="field"><span>Repeat passphrase</span>
            <input className="input" type="password" autoComplete="new-password" value={pw2} onChange={(e) => { setPw2(e.target.value); setErr('') }} data-testid="ai-sync-passphrase2" />
          </label>
          <div className="row" style={{ gap: 8, justifyContent: 'flex-end' }}>
            <button type="button" className="btn text sm" onClick={() => { setAskPass(false); setPw(''); setPw2(''); setErr('') }}>Cancel</button>
            <button
              type="button"
              className="btn primary sm"
              disabled={busy || pw.length < keySync.MIN_SYNC_PASSPHRASE || pw !== pw2}
              data-testid="ai-sync-passphrase-confirm"
              onClick={() => void pushWithPass(pw)}
            >
              {busy ? 'Encrypting…' : 'Encrypt & sync'}
            </button>
          </div>
        </div>
      )}
      {err && <p className="error-text small" role="alert">{err}</p>}
      {confirmRemoveDrive && (
        <ConfirmDialog
          title="Turn off AI key sync?"
          message="This removes the encrypted AI key file from Google Drive. Your AI key stays saved on this browser."
          confirmLabel="Turn off & remove"
          danger
          onConfirm={() => void removeFromDrive()}
          onClose={() => setConfirmRemoveDrive(false)}
        />
      )}
    </div>
  )
}

function AiSettingsDialog({ onClose }: { onClose: () => void }) {
  const ai = vault.useAiState()
  const syncState = keySync.useAiKeySyncState()
  const [replace, setReplace] = useState(false)
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [deleteFromDrive, setDeleteFromDrive] = useState(false)
  const [model, setModel] = useState(ai.sealed?.model ?? '')
  if (!ai.sealed) return null
  const info = providerInfo(ai.sealed.provider)
  const hasCloudCopy = syncState.syncEnabled || syncState.remoteEnvelope != null
  if (replace) return <Dialog title="Change AI key" onClose={onClose} wide><AiSetup onDone={onClose} /></Dialog>
  return (
    <Dialog title="AI settings" onClose={onClose} testId="ai-settings-dialog" footer={<button type="button" className="btn primary" onClick={onClose}>Done</button>}>
      <p style={{ marginTop: 0 }}><b>{info.name}</b> key, saved {new Date(ai.sealed.savedAt).toLocaleDateString()}. {ai.unlocked ? 'Unlocked now.' : 'Locked.'}</p>
      {/* Key actions first, so they're in view without scrolling to the end of the dialog. */}
      <div className="row" style={{ gap: 8, flexWrap: 'wrap', marginBottom: 12 }}>
        <button type="button" className="btn" onClick={() => setReplace(true)} data-testid="ai-change-key">Change key</button>
        {ai.unlocked && <button type="button" className="btn" onClick={() => vault.lock()}>Lock now</button>}
        <button type="button" className="btn danger" onClick={() => { setDeleteFromDrive(false); setConfirmDelete(true) }} data-testid="ai-delete-key">Delete key</button>
      </div>
      <ModelPicker provider={ai.sealed.provider} model={model} onChange={(m) => { setModel(m); vault.setModel(m) }} />
      <EffortField provider={ai.sealed.provider} model={model.trim() || info.defaultModel} />
      <label className="field"><span>Lock after</span>
        <select className="input" value={ai.prefs.idleMinutes} onChange={(e) => vault.updatePrefs({ idleMinutes: Number(e.target.value) })} data-testid="ai-idle">
          {[5, 15, 30, 60, 240].map((m) => <option key={m} value={m}>{m < 60 ? `${m} minutes` : `${m / 60} hour${m > 60 ? 's' : ''}`} without use</option>)}
        </select>
      </label>
      <AiKeySyncSettingsSection />
      <AiUsageSettings provider={ai.sealed.provider} />
      <BackupKeyField provider={ai.sealed.provider} />
      {ai.prefs.savedPrompts.length > 0 && <>
        <h3 className="section-label">Saved prompts</h3>
        <div className="chips" style={{ flexWrap: 'wrap' }}>
          {ai.prefs.savedPrompts.map((p) => <button key={p} type="button" className="chip" title="Remove" onClick={() => vault.removePrompt(p)}>{p}<Icon name="close" size={16} /></button>)}
        </div>
      </>}
      <WishList />
      <p className="muted" style={{ fontSize: 13 }}>Locked notes are never sent to the AI. Other notes are sent only when you ask the assistant something, and only the parts it needs.</p>
      {confirmDelete && (
        hasCloudCopy ? (
          <Dialog
            title="Delete the AI key?"
            onClose={() => setConfirmDelete(false)}
            testId="ai-delete-dialog"
            footer={
              <>
                <button type="button" className="btn text" onClick={() => setConfirmDelete(false)}>Cancel</button>
                <button
                  type="button"
                  className="btn danger"
                  data-testid="ai-delete-confirm"
                  onClick={async () => {
                    vault.deleteKey()
                    clearChat()
                    if (deleteFromDrive) {
                      const r = await drive.deleteSyncedAiKeyFromDrive()
                      store.toast(r.queued ? 'AI key deleted locally; Drive removal queued' : 'AI key deleted from this browser and Google Drive')
                    } else {
                      keySync.disableSyncLocal()
                      store.toast('AI key removed from this browser only (encrypted Google Drive copy kept)')
                    }
                    setConfirmDelete(false)
                    onClose()
                  }}
                >
                  Delete
                </button>
              </>
            }
          >
            <p style={{ marginTop: 0 }}>Choose where to remove your AI key. Your notes aren&apos;t affected.</p>
            <div className="chips" style={{ flexWrap: 'wrap' }}>
              <button
                type="button"
                className={`chip${!deleteFromDrive ? ' selected' : ''}`}
                aria-pressed={!deleteFromDrive}
                data-testid="ai-delete-local-only"
                onClick={() => setDeleteFromDrive(false)}
              >
                This device only
              </button>
              <button
                type="button"
                className={`chip${deleteFromDrive ? ' selected' : ''}`}
                aria-pressed={deleteFromDrive}
                data-testid="ai-delete-include-drive"
                onClick={() => setDeleteFromDrive(true)}
              >
                This device &amp; Google Drive
              </button>
            </div>
          </Dialog>
        ) : (
          <ConfirmDialog title="Delete the AI key?" message="AI features will be hidden until you add a key again. Your notes aren't affected." confirmLabel="Delete" danger
            onConfirm={() => { vault.deleteKey(); clearChat(); store.toast('AI key deleted'); onClose() }} onClose={() => setConfirmDelete(false)} />
        )
      )}
    </Dialog>
  )
}

/**
 * The Model menu: every model the saved key can chat with, as the provider lists them (like
 * `client.models.list()`), fetched when the key is unlocked and refreshed on request. "Other…" takes
 * a typed name for a model the list doesn't show.
 */
function ModelPicker({ provider, model, onChange }: { provider: ProviderId; model: string; onChange: (m: string) => void }) {
  const ai = vault.useAiState()
  const cached = ai.prefs.modelList?.provider === provider ? ai.prefs.modelList : undefined
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [typing, setTyping] = useState(false)
  const [typed, setTyped] = useState(model)
  const refresh = async () => {
    const cfg = vault.config()
    if (!cfg) return
    setLoading(true); setError('')
    const r = await testKey(provider, cfg.apiKey)
    setLoading(false)
    if (r.ok && r.models.length) vault.setModelList(provider, r.models)
    else setError(r.ok ? 'The service listed no chat models for this key.' : r.reason)
  }
  // Fetch the list when there's none yet or it's more than a day old.
  useEffect(() => {
    if (ai.unlocked && (!cached || Date.now() - cached.at > 86_400_000)) void refresh()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ai.unlocked, provider])
  const list = cached?.models.length ? cached.models : providerInfo(provider).models
  const options = list.includes(model) || !model ? list : [model, ...list]
  return (
    <div className="field" data-testid="ai-model-picker">
      <span>Model</span>
      <div className="row" style={{ gap: 8, alignItems: 'center' }}>
        {typing ? (
          <input className="input" style={{ flex: 1 }} autoFocus value={typed} placeholder="Model name" aria-label="Model name"
            onChange={(e) => setTyped(e.target.value)}
            onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); onChange(typed.trim()); setTyping(false) } }}
            onBlur={() => { if (typed.trim()) onChange(typed.trim()); setTyping(false) }} data-testid="ai-settings-model-typed" />
        ) : (
          <select className="input" style={{ flex: 1 }} value={model} aria-label="Model" data-testid="ai-settings-model"
            onChange={(e) => { if (e.target.value === '__other') { setTyped(model); setTyping(true) } else onChange(e.target.value) }}>
            {options.map((m) => <option key={m} value={m}>{m}</option>)}
            <option value="__other">Other (type a name)…</option>
          </select>
        )}
        <button type="button" className="icon-btn" aria-label="Refresh the model list" title="Get the model list from your key again" disabled={!ai.unlocked || loading} onClick={() => void refresh()} data-testid="ai-models-refresh"><Icon name="refresh" /></button>
      </div>
      <small className="muted" data-testid="ai-models-status">
        {loading ? 'Getting the models your key can use…'
          : error ? error
          : cached ? `${cached.models.length} models from your key, updated ${new Date(cached.at).toLocaleString()}.`
          : ai.unlocked ? '' : 'Unlock the key to list the models it can use.'}
      </small>
    </div>
  )
}

/**
 * Thinking effort for the model in the Model box. The choices are built for that model: from the
 * provider when the key is unlocked (Claude lists the levels each model takes; Gemini says whether
 * it thinks at all), otherwise from the providers' documented tables. Hidden for models that don't think.
 */
function EffortField({ provider, model }: { provider: ProviderId; model: string }) {
  const ai = vault.useAiState()
  const [info, setInfo] = useState<EffortInfo | null>(() => staticEffort(provider, model))
  const [checking, setChecking] = useState(false)
  useEffect(() => {
    setInfo(staticEffort(provider, model))
    const cfg = ai.unlocked ? vault.config() : null
    if (!cfg || cfg.provider !== provider) return
    let live = true
    const t = setTimeout(() => {
      setChecking(true)
      void fetchEffort(provider, cfg.apiKey, model).then((x) => { if (live) setInfo(x) }).finally(() => { if (live) setChecking(false) })
    }, 400)
    return () => { live = false; clearTimeout(t) }
  }, [provider, model, ai.unlocked])
  if (!info) return <p className="muted" style={{ fontSize: 13, marginTop: 0 }} data-testid="ai-effort-none">{checking ? 'Checking this model…' : 'This model has no thinking effort setting.'}</p>
  const saved = ai.prefs.efforts[vault.effortKey(provider, model)]
  const value = effectiveEffort(info, saved) ?? info.default
  const fallback = info.options.find((o) => o.value === info.default)?.label ?? info.default
  return (
    <label className="field"><span>Thinking effort</span>
      <select className="input" value={saved && info.options.some((o) => o.value === saved) ? value : ''} onChange={(e) => vault.setEffort(provider, model, e.target.value)} data-testid="ai-effort">
        <option value="">Default for this model: {fallback}</option>
        {info.options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
      </select>
      <small className="muted">{checking ? 'Checking what this model supports…' : 'More thinking can give better answers but takes longer and uses more of your quota.'}</small>
    </label>
  )
}

/**
 * An optional second key for the same service, used when the main key runs out of credits or quota
 * (say a free Gemini key from a second AI Studio project, next to a paid one). Sealed with the AI
 * password like the main key, and kept only in this browser.
 */
function BackupKeyField({ provider }: { provider: ProviderId }) {
  const ai = vault.useAiState()
  const [key, setKey] = useState('')
  const [pw, setPw] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const name = providerInfo(provider).name
  const save = async () => {
    setBusy(true); setError('')
    const t = await testKey(provider, key.trim())
    if (!t.ok) { setBusy(false); setError(t.reason); return }
    const ok = await vault.saveBackupKey(key, pw)
    setBusy(false)
    if (!ok) { setError('Wrong AI password.'); return }
    setKey(''); setPw('')
    store.toast('Backup key saved')
  }
  return (
    <div data-testid="ai-backup-key">
      <h3 className="section-label">Backup key</h3>
      {ai.hasBackup ? (
        <div className="row" style={{ gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
          <span style={{ flex: 1 }}>A backup {name} key is saved. If your main key runs out of credits or quota, it answers instead and the reply says so.</span>
          <button type="button" className="btn" onClick={() => { vault.removeBackupKey(); store.toast('Backup key removed') }} data-testid="ai-backup-remove">Remove</button>
        </div>
      ) : (
        <form onSubmit={(e) => { e.preventDefault(); if (key.trim().length > 10 && pw) void save() }}>
          <p className="muted" style={{ marginTop: 0, fontSize: 13 }}>Optional. A second {name} key{provider === 'gemini' ? ' from a separate AI Studio project without billing (free)' : ''}, used only when your main key runs out of credits or quota.</p>
          <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
            <input className="input" type="password" autoComplete="off" spellCheck={false} style={{ flex: '2 1 200px' }} placeholder={providerInfo(provider).keyHint} aria-label="Backup API key" value={key} onChange={(e) => { setKey(e.target.value); setError('') }} data-testid="ai-backup-input" />
            <input className="input" type="password" autoComplete="current-password" style={{ flex: '1 1 140px' }} placeholder="AI password" aria-label="AI password" value={pw} onChange={(e) => { setPw(e.target.value); setError('') }} data-testid="ai-backup-password" />
            <button type="submit" className="btn" disabled={busy || key.trim().length <= 10 || !pw} data-testid="ai-backup-save">{busy ? 'Checking…' : 'Save backup key'}</button>
          </div>
          {error && <p className="error-text" role="alert">{error}</p>}
        </form>
      )}
    </div>
  )
}

// ---------------- Chat ----------------
function AiChat() {
  const c = useChat()
  const ai = vault.useAiState()
  const [text, setText] = useState(() => { const p = pendingPrompt; pendingPrompt = ''; return p })
  const [context, setContext] = useState(() => { const x = pendingContext; pendingContext = null; return x })
  const [images, setImages] = useState<{ img: AiImage; url: string }[]>([])
  const [webcam, setWebcam] = useState(false)
  const useWebcam = canUseCamera()
  const fileInput = useRef<HTMLInputElement>(null)
  const cameraInput = useRef<HTMLInputElement>(null)
  const end = useRef<HTMLDivElement>(null)
  const input = useRef<HTMLTextAreaElement>(null)
  useEffect(() => {
    if (c.entries.length || c.busy || c.pending) end.current?.scrollIntoView({ block: 'end' })
  }, [c.entries.length, c.busy, c.pending])
  const dictation = useDictation(text, setText)
  const closeLibraryEditor = useCallback(() => setEditLibrary(false), [])
  const voice = useVoiceMode(setText, context)
  const [presetsAt, setPresetsAt] = useState<HTMLElement | null>(null)
  const [editLibrary, setEditLibrary] = useState(false)

  const addImages = async (files: Iterable<Blob>) => {
    const out: { img: AiImage; url: string }[] = []
    for (const f of files) if (f.type.startsWith('image/')) out.push({ img: await blobToAiImage(f), url: URL.createObjectURL(f) })
    setImages((x) => [...x, ...out].slice(0, 4))
  }
  const submit = (t = text) => {
    const q = t.trim()
    if (!q && !images.length) return
    dictation.stop()
    void send(q || 'Read this image and save what matters as a note.', images.map((i) => i.img), context)
    setText('')
    images.forEach((i) => URL.revokeObjectURL(i.url))
    setImages([])
  }

  return (
    <div className="ai-chat" data-testid="ai-chat">
      {(c.selected?.length ?? 0) > 0 && (
        <div className="chips" style={{ flexWrap: 'wrap' }} data-testid="ai-selection">
          <span className="chip selected">{c.selected!.length} note{c.selected!.length > 1 ? 's' : ''} selected
            <button type="button" className="icon-btn sm" aria-label="Clear the selection" data-testid="ai-selection-clear" onClick={() => setChat({ selected: [] })}><Icon name="close" size={16} /></button></span>
          {SELECTION_PROMPTS.map((p) => <button key={p} type="button" className="chip" disabled={!!c.busy} onClick={() => submit(p)}>{p}</button>)}
        </div>
      )}
      {context && <div className="chips"><span className="chip selected">About: {context.title}<button type="button" className="icon-btn sm" aria-label="Stop using this note" onClick={() => setContext(null)}><Icon name="close" size={16} /></button></span></div>}
      {!c.entries.length && (
        <div className="panel" style={{ marginTop: 8 }}>
          <p style={{ marginTop: 0 }}>Ask in any language. I can search your notes, answer questions about them, create notes and checklists, set reminders, tag, pin, archive, merge, split and tidy up. I ask before big changes, and every change can be undone.</p>
          <div className="chips" style={{ flexWrap: 'wrap' }}>
            {STARTER_PROMPTS.map((p) => <button key={p} type="button" className="chip" onClick={() => submit(p)}>{p}</button>)}
          </div>
        </div>
      )}
      {!c.entries.length && <JournalCard onReflect={() => submit('Reflect gently on my journal notes from the past week: mood, themes and one small suggestion')} />}
      <div className="ai-messages" aria-live="polite">
        {c.entries.map((e) => <ChatBubble key={e.id} entry={e} />)}
        {c.pending && <ApprovalCard pending={c.pending} />}
        {c.busy && !c.pending && <div className="ai-bubble ai" data-testid="ai-busy"><span className="ai-dots" aria-hidden="true" /> {c.busy} <button type="button" className="btn text" onClick={() => controller?.abort()}>Stop</button></div>}
        <div ref={end} />
      </div>
      {ai.prefs.savedPrompts.length > 0 && (
        <div className="chips" aria-label="Saved prompts">
          {ai.prefs.savedPrompts.map((p) => <button key={p} type="button" className="chip" onClick={() => submit(p)} data-testid="ai-saved-prompt">{p}</button>)}
        </div>
      )}
      {images.length > 0 && <div className="ai-thumbs">{images.map((i, n) => (
        <span key={i.url} className="ai-thumb"><img src={i.url} alt={`Image ${n + 1}`} /><button type="button" className="icon-btn sm" aria-label="Remove image" onClick={() => setImages((x) => x.filter((y) => y !== i))}><Icon name="close" size={16} /></button></span>
      ))}</div>}
      <form className="ai-input" onSubmit={(e) => { e.preventDefault(); submit() }}>
        <button type="button" className="icon-btn" aria-label="Add a photo" title="Add a photo (receipt, handwriting…)" onClick={() => fileInput.current?.click()}><Icon name="add_image" /></button>
        <button type="button" className="icon-btn" aria-label="Take a photo" title="Take a photo" data-testid="ai-camera" onClick={() => { if (useWebcam) setWebcam(true); else cameraInput.current?.click() }}><Icon name="camera" /></button>
        <textarea ref={input} className="input" rows={1} value={text} placeholder="Ask or tell MyKeep anything…" aria-label="Message to the AI" data-testid="ai-input"
          onChange={(e) => setText(e.target.value)}
          onPaste={(e) => { const files = [...e.clipboardData.files]; if (files.some((f) => f.type.startsWith('image/'))) { e.preventDefault(); void addImages(files) } }}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) { e.preventDefault(); submit() } }} />
        <button type="button" className={`chip ai-presets-btn${presetsAt ? ' selected' : ''}`} aria-haspopup="menu" aria-expanded={!!presetsAt}
          title="Prompt library: pick a preset and it runs" data-testid="ai-presets"
          onClick={(e) => setPresetsAt(presetsAt ? null : e.currentTarget)}><Icon name="toc" size={18} /> Presets</button>
        {voice.available && (
          <button type="button" className={`icon-btn${voice.on ? ' ai-mic-on' : ''}`} aria-pressed={voice.on}
            aria-label={voice.on ? 'Stop voice conversation' : 'Voice conversation'} title={voice.on ? 'Stop voice conversation' : 'Voice conversation: talk hands-free and hear the answers'}
            data-testid="ai-voice" onClick={() => { dictation.stop(); voice.toggle() }}><Icon name="volume" /></button>
        )}
        {dictation.available && (
          <button type="button" className={`icon-btn${dictation.listening ? ' ai-mic-on' : ''}`} aria-pressed={dictation.listening}
            aria-label={dictation.listening ? 'Stop dictating' : 'Dictate'} title={dictation.listening ? 'Stop dictating' : 'Dictate: speak your request'}
            data-testid="ai-mic" onClick={() => { if (dictation.listening) dictation.stop(); else { dictation.start(); input.current?.focus() } }}><Icon name="mic" /></button>
        )}
        <button type="button" className="icon-btn" aria-label="Save this prompt" title="Save this prompt for later" disabled={!text.trim()} onClick={() => { vault.savePrompt(text); store.toast('Prompt saved') }}><Icon name="bookmark_add" /></button>
        <button type="submit" className="btn primary" disabled={!!c.busy || (!text.trim() && !images.length)} data-testid="ai-send">Send</button>
      </form>
      <div className="row" style={{ alignItems: 'center', justifyContent: 'space-between', gap: 8, flexWrap: 'wrap' }}>
        <IncludeLockedToggle on={!!c.includeLocked} provider={providerInfo(ai.sealed!.provider).name} />
        {c.entries.length > 0 && <button type="button" className="btn text" onClick={clearChat} data-testid="ai-new-chat">New chat</button>}
      </div>
      <input ref={fileInput} type="file" accept="image/*" multiple hidden onChange={(e) => { void addImages([...(e.target.files ?? [])]); e.target.value = '' }} />
      <input ref={cameraInput} type="file" accept="image/*" capture="environment" hidden onChange={(e) => { void addImages([...(e.target.files ?? [])]); e.target.value = '' }} />
      {presetsAt && <PromptLibrary anchor={presetsAt} disabled={!!c.busy} noteType={context ? (store.noteById(context.noteId)?.noteType ?? null) : null} onClose={() => setPresetsAt(null)}
        onPick={(p) => { setPresetsAt(null); if (needsCompletion(p)) { setText(p.slice(0, -1)); requestAnimationFrame(() => { const el = input.current; el?.focus(); el?.setSelectionRange(el.value.length, el.value.length) }) } else { setText(p); submit(p) } }}
        onEdit={() => { setPresetsAt(null); setEditLibrary(true) }} />}
      {editLibrary && <PromptLibraryEditor onClose={closeLibraryEditor} />}
      {webcam && <CameraDialog photoOnly onClose={() => setWebcam(false)} onSave={async (shot) => { await addImages([shot.blob]); setWebcam(false) }} />}
    </div>
  )
}

// ---------------- Prompt library (presets grouped by topic; picking one sends it) ----------------
function PromptLibrary({ anchor, disabled, onPick, onEdit, onClose, noteType = null }: { anchor: HTMLElement; disabled: boolean; onPick: (p: string) => void; onEdit: () => void; onClose: () => void; noteType?: 'TEXT' | 'CHECKLIST' | null }) {
  const ref = useRef<HTMLDivElement>(null)
  const [query, setQuery] = useState('')
  const all = resolveLibrary(usePromptLibrary()).filter((x) => x.prompts.length > 0).map((x) => ({ ...x, prompts: byUse(x.prompts, (p) => p.text) }))
  // Presets that fit the note the assistant was opened from come first.
  const fit = contextGroups(noteType)
  const suggested = fit.length ? [...new Set(ACTIONS.filter((a) => fit.includes(a.group)).map((a) => a.preset))].map((text): { text: string; builtIn: boolean; id?: string } => ({ text, builtIn: true })) : []
  const groups = suggested.length ? [{ id: 'suggested', name: 'For this note', icon: 'sparkle', builtIn: true, prompts: suggested, hiddenCount: 0 }, ...all] : all
  const found = searchPresets(all, query)
  const [group, setGroup] = useState(0)
  const [pos, setPos] = useState<{ top: number; left: number; maxHeight?: number }>({ top: -9999, left: -9999 })
  // Opens above the Presets button (where the room usually is), else below; never over the button.
  useLayoutEffect(() => {
    const r = anchor.getBoundingClientRect()
    const el = ref.current!
    const width = el.getBoundingClientRect().width
    const natural = el.scrollHeight
    const above = r.top - 14
    const below = window.innerHeight - r.bottom - 14
    const left = Math.max(8, Math.min(r.left, window.innerWidth - width - 8))
    if (above >= below) {
      const h = Math.min(natural, above, 520)
      setPos({ top: r.top - 6 - h, left, maxHeight: h })
    } else {
      setPos({ top: r.bottom + 6, left, maxHeight: Math.min(below, 520) })
    }
  }, [anchor, group])
  useEffect(() => { ref.current?.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')?.focus() }, [])
  useEffect(() => {
    const onDown = (e: MouseEvent) => { if (!ref.current?.contains(e.target as Node) && !anchor.contains(e.target as Node)) onClose() }
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.stopPropagation(); onClose(); anchor.focus() }
      else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
        e.preventDefault()
        const bs = [...ref.current!.querySelectorAll<HTMLElement>('[role="menuitem"]')]
        const i = bs.indexOf(document.activeElement as HTMLElement)
        bs[i < 0 ? 0 : (i + (e.key === 'ArrowDown' ? 1 : bs.length - 1)) % bs.length]?.focus()
      } else if ((e.key === 'ArrowLeft' || e.key === 'ArrowRight') && (document.activeElement as HTMLElement)?.getAttribute('role') === 'tab') {
        e.preventDefault()
        const n = groups.length
        const next = (group + (e.key === 'ArrowRight' ? 1 : n - 1)) % n
        setGroup(next)
        requestAnimationFrame(() => ref.current?.querySelectorAll<HTMLElement>('[role="tab"]')[next]?.focus())
      }
    }
    window.addEventListener('mousedown', onDown)
    window.addEventListener('keydown', onKey, true)
    window.addEventListener('resize', onClose)
    return () => { window.removeEventListener('mousedown', onDown); window.removeEventListener('keydown', onKey, true); window.removeEventListener('resize', onClose) }
  }, [anchor, group, groups.length, onClose])
  const g = groups[Math.min(group, groups.length - 1)]
  return createPortal(
    <div className="menu ai-prompt-lib" ref={ref} style={pos} data-testid="ai-presets-menu">
      <div className="ai-presets-head">Prompt library</div>
      <input className="input" type="search" placeholder="Search presets" aria-label="Search presets" value={query} data-testid="ai-presets-search"
        style={{ margin: '0 12px 6px', width: 'calc(100% - 24px)' }} onChange={(e) => setQuery(e.target.value)} />
      {query.trim() ? (
        <div role="menu" aria-label="Matching presets">
          {found.length ? found.map((p) => (
            <button key={p.text} type="button" role="menuitem" disabled={disabled} data-testid="ai-preset" onClick={() => { notePresetUse(p.text); onPick(p.text) }}><span>{p.text}</span></button>
          )) : <p className="muted small" style={{ margin: '4px 12px' }}>No preset matches.</p>}
        </div>
      ) : <>
      <div className="ai-presets-tabs" role="tablist" aria-label="Preset groups">
        {groups.map((x, i) => (
          <button key={x.id} type="button" role="tab" aria-selected={x === g} tabIndex={x === g ? 0 : -1}
            className={`chip${x === g ? ' selected' : ''}`} onClick={() => setGroup(i)}><Icon name={x.icon} size={16} /> {x.name}</button>
        ))}
      </div>
      {g ? (
        <div role="menu" aria-label={g.name}>
          {g.prompts.map((p) => (
            <button key={p.id ?? p.text} type="button" role="menuitem" disabled={disabled} data-testid="ai-preset" onClick={() => { notePresetUse(p.text); onPick(p.text) }}><span>{p.text}</span></button>
          ))}
        </div>
      ) : <p className="muted small" style={{ margin: '4px 12px' }}>Every preset is hidden. Edit the library to add your own or show them again.</p>}
      </>}
      <div className="ai-presets-foot">
        <button type="button" data-testid="ai-presets-edit" onClick={onEdit}><Icon name="edit" size={18} /> Edit library</button>
      </div>
      {disabled && <p className="muted small" style={{ margin: '4px 12px 8px' }}>Wait for the current answer to finish.</p>}
    </div>,
    document.body,
  )
}

// ---------------- Dictation (browser speech recognition; same mic as Android's AI box) ----------------
type SpeechRec = {
  continuous: boolean; interimResults: boolean; lang: string; start(): void; stop(): void
  onresult: ((e: { resultIndex: number; results: { isFinal: boolean; 0: { transcript: string } }[] & { length: number } }) => void) | null
  onend: (() => void) | null; onerror: ((e: { error?: string }) => void) | null
}
function speechCtor(): (new () => SpeechRec) | undefined {
  const w = window as unknown as { SpeechRecognition?: new () => SpeechRec; webkitSpeechRecognition?: new () => SpeechRec }
  return w.SpeechRecognition ?? w.webkitSpeechRecognition
}

/** Speech goes into the message box as you talk (live words shown, then kept when final). */
function useDictation(text: string, setText: (t: string) => void) {
  const Ctor = speechCtor()
  const [listening, setListening] = useState(false)
  const rec = useRef<SpeechRec | null>(null)
  const textRef = useRef(text)
  textRef.current = text
  const stop = () => { try { rec.current?.stop() } catch { /* already stopped */ } rec.current = null; setListening(false) }
  const start = () => {
    if (!Ctor || rec.current) return
    const base = textRef.current.trimEnd()
    let finals = ''
    const r = new Ctor()
    r.continuous = true
    r.interimResults = true
    r.lang = navigator.language || 'en-US'
    r.onresult = (e) => {
      let interim = ''
      for (let i = e.resultIndex; i < e.results.length; i++) {
        const t = e.results[i][0].transcript
        if (e.results[i].isFinal) finals += t
        else interim += t
      }
      const said = (finals + interim).trim()
      setText(base && said ? `${base} ${said}` : base || said)
    }
    r.onend = () => { if (rec.current === r) { rec.current = null; setListening(false) } }
    r.onerror = (e) => {
      if (e.error === 'not-allowed' || e.error === 'service-not-allowed') store.toast('Allow the microphone for this site to dictate')
      else if (e.error === 'audio-capture') store.toast('No microphone found')
      else if (e.error === 'network') store.toast("Dictation isn't available right now. Check your connection.")
      else if (e.error && e.error !== 'no-speech' && e.error !== 'aborted') store.toast("Couldn't hear you. Try again.")
    }
    try { r.start(); rec.current = r; setListening(true) } catch { setListening(false) }
  }
  useEffect(() => () => { try { rec.current?.stop() } catch { /* ignore */ } }, [])
  return { available: !!Ctor, listening, start, stop }
}

// ---------------- Voice conversation (hands-free; same as Android's) ----------------
/**
 * Talk to the assistant: it listens for one request, sends it, reads the answer aloud and listens
 * again, until turned off or nothing is heard twice in a row.
 */
function useVoiceMode(setText: (t: string) => void, context: { noteId: string; title: string } | null) {
  const Ctor = speechCtor()
  const available = !!Ctor && typeof window !== 'undefined' && 'speechSynthesis' in window
  const [on, setOn] = useState(false)
  const active = useRef(false)
  const rec = useRef<SpeechRec | null>(null)
  const ctx = useRef(context)
  ctx.current = context

  const stop = () => {
    active.current = false
    setOn(false)
    try { rec.current?.stop() } catch { /* already stopped */ }
    rec.current = null
    if (available) speechSynthesis.cancel()
  }
  const listenOnce = () => new Promise<string>((resolve) => {
    if (!Ctor) { resolve(''); return }
    const r = new Ctor()
    r.continuous = false
    r.interimResults = true
    r.lang = navigator.language || 'en-US'
    let heard = ''
    r.onresult = (e) => {
      let all = ''
      for (let i = 0; i < e.results.length; i++) all += e.results[i][0].transcript
      heard = all.trim()
      setText(heard)
    }
    r.onerror = (e) => { if (e.error === 'not-allowed' || e.error === 'service-not-allowed') { store.toast('Allow the microphone for this site to talk to the AI'); stop() } }
    r.onend = () => { rec.current = null; resolve(heard) }
    try { r.start(); rec.current = r } catch { resolve('') }
  })
  const speak = (t: string) => new Promise<void>((resolve) => {
    const u = new SpeechSynthesisUtterance(t)
    u.lang = navigator.language || 'en-US'
    u.onend = () => resolve()
    u.onerror = () => resolve()
    speechSynthesis.cancel()
    speechSynthesis.speak(u)
  })
  const converse = async () => {
    let misses = 0
    while (active.current) {
      const said = await listenOnce()
      if (!active.current) break
      if (!said) {
        if (++misses >= 2) { stop(); store.toast('Voice conversation stopped: nothing heard'); break }
        continue
      }
      misses = 0
      setText('')
      await send(said, [], ctx.current)
      if (!active.current) break
      const last = chat.entries[chat.entries.length - 1]
      if (last && last.kind !== 'user') await speak(speakable(last.text) || 'Done.')
    }
  }
  const toggle = () => {
    if (active.current) { stop(); return }
    active.current = true
    setOn(true)
    void converse()
  }
  useEffect(() => () => { active.current = false; try { rec.current?.stop() } catch { /* ignore */ } if (available) speechSynthesis.cancel() }, [available])
  return { available, on, toggle }
}

function RetryButton({ retry }: { retry: Retry }) {
  const busy = !!useChat().busy
  return (
    <div style={{ marginTop: 6 }}>
      <button type="button" className="btn text" data-testid="ai-retry" disabled={busy} onClick={() => void send(retry.text, [], retry.context)}>
        <Icon name="refresh" size={18} />Retry
      </button>
    </div>
  )
}

function ChatBubble({ entry }: { entry: ChatEntry }) {
  if (entry.kind === 'user') return <div className="ai-bubble user">{entry.text}{entry.images > 0 && <span className="muted"> · {entry.images} image{entry.images > 1 ? 's' : ''}</span>}</div>
  if (entry.kind === 'error') return <div className="ai-bubble error" role="alert" data-testid="ai-error">{entry.text}{entry.retry && <RetryButton retry={entry.retry} />}</div>
  const fx = entry.effects
  const changed = fx.before.length + fx.created.length + (fx.tagsBefore?.length ?? 0) + (fx.templatesCreated?.length ?? 0) + (fx.pinToggles?.length ?? 0) > 0 || !!fx.searchesBefore || !!fx.settingsBefore || !!fx.lockScreenBefore
  return (
    <div className="ai-bubble ai" data-testid="ai-reply">
      <Markdown text={entry.text} />
      {entry.usedBackupKey && <p className="muted small" style={{ margin: '4px 0' }} data-testid="ai-used-backup">Your main key is out of credits or quota, so your backup key answered.</p>}
      {entry.answeredBy && <p className="muted small" style={{ margin: '4px 0' }} data-testid="ai-answered-by">Answered by {entry.answeredBy} because {entry.busyModel ?? 'your model'} was busy.</p>}
      {fx.actions.length > 0 && <ul className="ai-actions">{fx.actions.map((a, i) => <li key={i}><Icon name="check" size={16} /> {a}</li>)}</ul>}
      {(fx.permanent?.length ?? 0) > 0 && <p className="muted small" style={{ margin: '4px 0' }}>Undo can't bring back: {fx.permanent!.join('; ')}.</p>}
      {fx.sources.length > 0 && <Sources ids={fx.sources.slice(0, 12)} />}
      {entry.retry && <RetryButton retry={entry.retry} />}
      {changed && (
        <div style={{ marginTop: 6 }}>
          {entry.undone ? <span className="muted">Undone</span> : (
            <button type="button" className="btn text" data-testid="ai-undo" onClick={async () => {
              await undoEffects(fx, storePort)
              setChat({ entries: chat.entries.map((x) => (x.id === entry.id ? { ...x, undone: true } as ChatEntry : x)) })
              store.toast('AI changes undone')
            }}><Icon name="undo" size={18} />Undo</button>
          )}
        </div>
      )}
    </div>
  )
}

/**
 * "Include locked notes" in the prompt box. Off by default. Turning it on shows what that means
 * for privacy and asks for the vault PIN when the vault is locked; only notes that are unlocked
 * right now are used. Same switch on Android.
 */
function IncludeLockedToggle({ on, provider }: { on: boolean; provider: string }) {
  const vaultSetUp = store.useStore((s) => !!s.vaultMaterial)
  const unlocked = store.useStore((s) => s.vaultUnlocked)
  const [warn, setWarn] = useState(false)
  const [pin, setPin] = useState(false)
  const enable = () => { setWarn(false); if (vaultSetUp && !unlocked) setPin(true); else setChat({ includeLocked: true }) }
  return (
    <>
      <label className="chip" style={{ cursor: 'pointer' }} title="Let the assistant read and change locked notes that are unlocked now" data-testid="ai-include-locked-label">
        <input type="checkbox" checked={on} data-testid="ai-include-locked" onChange={(e) => { if (e.target.checked) setWarn(true); else setChat({ includeLocked: false }) }} />
        <Icon name="lock" size={16} /> Include locked notes
      </label>
      {warn && <ConfirmDialog title="Include locked notes?" confirmLabel="Include them"
        message={`For this chat, locked notes that are unlocked right now (the vault, or a note you opened with its own password) are sent to ${provider} when the assistant needs them, and it can change them. Free API tiers may keep what you send and use it to improve their models, so only do this with a paid key or if you're fine with that. Changed notes stay locked.`}
        onClose={() => setWarn(false)} onConfirm={enable} />}
      {pin && <PinDialog mode="unlock" onClose={() => setPin(false)} onSubmit={async (p) => { if (await store.unlockVault(p)) { setPin(false); setChat({ includeLocked: true }); return null } return 'Wrong PIN' }} />}
    </>
  )
}

/** Asks before a merge, split or move, or shows a plan with what can and can't be done. */
function ApprovalCard({ pending }: { pending: Pending }) {
  const a = pending.approval
  const plan = a.kind === 'plan'
  const question = a.kind === 'question'
  // A plan's steps can be unticked; only the ticked ones run.
  const [picked, setPicked] = useState<boolean[]>(() => a.lines.map((_, i) => !!a.pickable?.[i]))
  const pickable = plan && (a.pickable?.some(Boolean) ?? false)
  const count = picked.filter(Boolean).length
  return (
    <div className="ai-bubble ai" role="group" aria-label={a.title} data-testid="ai-approval">
      <b>{a.title}</b>
      {a.lines.length > 0 && (
        <ul className="ai-actions">{a.lines.map((l, i) => (
          <li key={i}>{pickable && a.pickable?.[i]
            ? <label style={{ display: 'flex', gap: 6, alignItems: 'flex-start', cursor: 'pointer' }}>
                <input type="checkbox" checked={picked[i]} data-testid="ai-plan-step" onChange={(e) => setPicked((p) => p.map((x, j) => (j === i ? e.target.checked : x)))} />
                <span>{l.replace(/^✓ /, '')}</span>
              </label>
            : plan ? l : `• ${l}`}</li>
        ))}</ul>
      )}
      <p className="muted small" style={{ margin: '4px 0' }}>{question ? 'Either way, Undo puts everything back.' : pickable ? 'Untick any step you don\'t want. Undo puts everything back.' : plan ? '' : 'You can undo it afterwards.'}</p>
      <div className="row" style={{ gap: 8, marginTop: 6 }}>
        <button type="button" className={`btn ${question ? 'tonal' : 'primary'}`} disabled={pickable && count === 0}
          onClick={() => { if (plan) a.picked = picked; answer(true) }} data-testid="ai-approve">
          {a.yes ?? (pickable ? `Run ${count === a.lines.length ? 'all' : count} ${count === 1 ? 'step' : 'steps'}` : plan ? 'Run the doable steps' : 'Apply')}
        </button>
        <button type="button" className={question ? 'btn primary' : 'btn text'} onClick={() => answer(false)} data-testid="ai-decline">{a.no ?? 'Cancel'}</button>
      </div>
    </div>
  )
}

/** Steps the assistant couldn't do, for deciding what to build next. */
function WishList() {
  const list = useSyncExternalStore(subscribeWishes, wishes)
  return (
    <>
      <h3 className="section-label">AI wish list</h3>
      {list.length === 0 ? <p className="muted small" data-testid="ai-wishes-empty">Things you ask for that the assistant can't do yet show up here.</p> : (
        <div data-testid="ai-wishes">
          <ul className="ai-actions">{list.map((w) => (
            <li key={w.step} title={`Asked: ${w.request}`}>{w.step} <span className="muted small">· {new Date(w.at).toLocaleDateString()}</span>
              <button type="button" className="icon-btn sm" aria-label={`Remove ${w.step}`} onClick={() => removeWish(w.step)}><Icon name="close" size={16} /></button></li>
          ))}</ul>
          <button type="button" className="btn text" onClick={() => clearWishes()}>Clear the wish list</button>
        </div>
      )}
    </>
  )
}

/** Notes under a reply. Each can be ticked, so the next message can act on them. */
function Sources({ ids }: { ids: string[] }) {
  const c = useChat()
  const shown = store.useStore((s) => ids.filter((id) => { const n = s.stored.find((x) => x.id === id); return n && !isPrivate(n) }).join(','))
  const list = shown ? shown.split(',') : []
  const sel = c.selected ?? []
  const all = list.length > 0 && list.every((id) => sel.includes(id))
  return (
    <>
      <div className="ai-sources">{list.map((id) => <SourceCard key={id} id={id} selected={sel.includes(id)} />)}</div>
      {list.length > 1 && (
        <button type="button" className="btn text" data-testid="ai-select-all" onClick={() => toggleSelected(list, !all)}>
          <Icon name={all ? 'close' : 'check'} size={18} />{all ? 'Clear selection' : `Select all ${list.length}`}
        </button>
      )}
    </>
  )
}

function SourceCard({ id, selected }: { id: string; selected: boolean }) {
  const n = store.useStore((s) => s.stored.find((x) => x.id === id))
  if (!n || isPrivate(n)) return null
  const items = sortedChecklist(n)
  const preview = n.noteType === 'CHECKLIST' ? items.slice(0, 3).map((c) => `${c.isChecked ? '☑' : '☐'} ${c.text}`).join('  ') : n.body.replace(/\s+/g, ' ').slice(0, 90)
  return (
    <div className={`ai-source-row${selected ? ' selected' : ''}`}>
      <input type="checkbox" checked={selected} aria-label={`Select ${n.title.trim() || 'Untitled'}`} data-testid="ai-select" onChange={(e) => toggleSelected([id], e.target.checked)} />
      <button type="button" className="ai-source" onClick={() => openNote(id)} data-testid="ai-source">
        <b>{n.title.trim() || 'Untitled'}</b>
        <span className="muted">{n.isTrashed ? 'In trash · ' : n.isArchived ? 'Archived · ' : ''}{preview}</span>
      </button>
    </div>
  )
}

/** Prompted journaling: today's question, written up as a journal note in one tap. Same card on Android. */
function JournalCard({ onReflect }: { onReflect: () => void }) {
  const q = journalQuestion()
  const write = async () => {
    const tag = await store.ensureTagPath('Journal')
    const day = new Date().toLocaleDateString([], { day: 'numeric', month: 'short', year: 'numeric' })
    const n = await store.createNote({ title: `Journal · ${day}`, body: `**${q}**\n\n`, tagIds: tag ? [tag.id] : [] }, 'Journal question')
    location.hash = `#/notes?note=${encodeURIComponent(n.id)}`
  }
  return (
    <div className="panel" style={{ marginTop: 8 }} data-testid="ai-journal">
      <h3 className="section-label" style={{ marginTop: 0 }}><Icon name="journal" size={16} /> Today's journal question</h3>
      <p style={{ margin: '4px 0 8px', fontSize: 17 }}>{q}</p>
      <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
        <button type="button" className="btn tonal" onClick={() => void write()} data-testid="ai-journal-write"><Icon name="edit" size={18} />Write it</button>
        <button type="button" className="btn text" onClick={onReflect}>Reflect on my week</button>
      </div>
    </div>
  )
}
