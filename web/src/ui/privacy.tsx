// Encrypted backups and password-protected exports, the whole-app lock (passkey), the
// cross-device clipboard and the floating quick note.
import { useEffect, useRef, useState } from 'react'
import * as store from '../store'
import * as prefsStore from '../insightsStore'
import * as vault from '../vault'
import { buildBundle } from '../sync/bundle'
import { importJsonBundle } from '../domain/takeout'
import { MIN_EXPORT_PASSWORD, decryptExport, encryptExport, isSecureExport } from '../domain/secureExport'
import { latestClip, noteTitle } from '../domain/insights'
import { isPrivate } from '../model'
import { Icon } from './Icon'
import { Dialog, copyText } from './common'

function download(name: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'application/json' }))
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}

// ---------------- Encrypted backup / password-protected export ----------------
export function SecureExportPanel() {
  const [dialog, setDialog] = useState<null | 'export' | { text: string }>(null)
  const input = useRef<HTMLInputElement>(null)
  return (
    <div className="panel" data-testid="secure-export">
      <h3>Encrypted backup</h3>
      <p className="muted">A backup locked with a password you choose (AES-256). Only someone with the password can open it, on the web or the phone. Pictures and recordings stay in your Google Drive sync.</p>
      <div className="row" style={{ flexWrap: 'wrap', gap: 8 }}>
        <button type="button" className="btn" data-testid="secure-export-open" onClick={() => setDialog('export')}><Icon name="lock" size={18} /><span>Download encrypted backup</span></button>
        <button type="button" className="btn" onClick={() => input.current?.click()}><Icon name="upload" size={18} /><span>Restore encrypted backup</span></button>
      </div>
      <input ref={input} type="file" accept=".json,application/json" hidden data-testid="secure-import-file" onChange={async (e) => {
        const f = e.target.files?.[0]
        e.target.value = ''
        if (!f) return
        const text = await f.text()
        if (!isSecureExport(text)) { store.toast("That isn't an encrypted MyKeep backup"); return }
        setDialog({ text })
      }} />
      {dialog === 'export' && <ExportDialog onClose={() => setDialog(null)} />}
      {dialog && dialog !== 'export' && <ImportDialog text={dialog.text} onClose={() => setDialog(null)} />}
    </div>
  )
}

function ExportDialog({ onClose }: { onClose: () => void }) {
  const [pw, setPw] = useState('')
  const [pw2, setPw2] = useState('')
  const [busy, setBusy] = useState(false)
  const ok = pw.length >= MIN_EXPORT_PASSWORD && pw === pw2
  return (
    <Dialog title="Download encrypted backup" onClose={onClose} testId="secure-export-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!ok || busy} data-testid="secure-export-go" onClick={async () => {
        setBusy(true)
        const s = store.getState()
        const bundle = buildBundle(s.stored, s.tags, s.vaultMaterial, s.tombstones)
        const file = await encryptExport(JSON.stringify(bundle), pw)
        download(`mykeep-encrypted-${new Date().toISOString().slice(0, 10)}.json`, JSON.stringify(file))
        store.toast('Encrypted backup downloaded. Keep the password safe: it cannot be recovered.')
        onClose()
      }}>Download</button>
    </>}>
      <label className="field"><span>Password (at least {MIN_EXPORT_PASSWORD} characters)</span><input className="input" type="password" autoComplete="new-password" value={pw} data-testid="secure-export-pw" onChange={(e) => setPw(e.target.value)} /></label>
      <label className="field"><span>Repeat the password</span><input className="input" type="password" autoComplete="new-password" value={pw2} data-testid="secure-export-pw2" onChange={(e) => setPw2(e.target.value)} /></label>
      {pw2 && pw !== pw2 && <p className="error-text">The passwords don't match.</p>}
    </Dialog>
  )
}

function ImportDialog({ text, onClose }: { text: string; onClose: () => void }) {
  const [pw, setPw] = useState('')
  const [err, setErr] = useState('')
  return (
    <Dialog title="Restore encrypted backup" onClose={onClose} testId="secure-import-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={!pw} data-testid="secure-import-go" onClick={async () => {
        const plain = await decryptExport(text, pw)
        if (plain == null) { setErr('Wrong password, or the file is damaged.'); return }
        try {
          const n = await importJsonBundle(new File([plain], 'backup.json', { type: 'application/json' }))
          store.toast(`Restored ${n} notes`)
          onClose()
        } catch { setErr("The file opened but isn't a MyKeep backup.") }
      }}>Restore</button>
    </>}>
      <label className="field"><span>Password</span><input className="input" type="password" autoFocus value={pw} data-testid="secure-import-pw" onChange={(e) => { setPw(e.target.value); setErr('') }} /></label>
      {err && <p className="error-text">{err}</p>}
    </Dialog>
  )
}

// ---------------- App lock (passkey) ----------------
const rand = (n: number) => crypto.getRandomValues(new Uint8Array(n))
export const passkeysSupported = () => typeof window.PublicKeyCredential === 'function' && !!navigator.credentials

async function createPasskey(): Promise<string> {
  const cred = await navigator.credentials.create({
    publicKey: {
      challenge: rand(32), rp: { name: 'MyKeep' },
      user: { id: rand(16), name: 'MyKeep app lock', displayName: 'MyKeep app lock' },
      pubKeyCredParams: [{ type: 'public-key', alg: -7 }, { type: 'public-key', alg: -257 }],
      authenticatorSelection: { userVerification: 'required', residentKey: 'discouraged' },
      timeout: 60_000,
    },
  }) as PublicKeyCredential | null
  if (!cred) throw new Error('No passkey')
  return vault.b64encode(new Uint8Array(cred.rawId))
}

async function checkPasskey(credId: string): Promise<boolean> {
  try {
    const cred = await navigator.credentials.get({
      publicKey: { challenge: rand(32), allowCredentials: [{ type: 'public-key', id: vault.b64decode(credId) as Uint8Array<ArrayBuffer> }], userVerification: 'required', timeout: 60_000 },
    })
    return !!cred
  } catch { return false }
}

export function AppLockSettings() {
  const prefs = prefsStore.usePrefs()
  const [busy, setBusy] = useState(false)
  return (
    <div className="panel" data-testid="app-lock-settings">
      <h3>App lock</h3>
      <p className="muted">Ask for your fingerprint, face or device PIN (a passkey) whenever MyKeep opens, and after 5 minutes in the background.</p>
      {!passkeysSupported() ? <p className="muted small">This browser doesn't support passkeys.</p> : prefs.appLock ? (
        <button type="button" className="btn" disabled={busy} onClick={async () => {
          setBusy(true)
          if (await checkPasskey(prefs.appLockCredId)) { await prefsStore.updatePrefs({ appLock: false, appLockCredId: '' }); store.toast('App lock is off') }
          setBusy(false)
        }}><Icon name="lock" size={18} /><span>Turn off app lock</span></button>
      ) : (
        <button type="button" className="btn" disabled={busy} data-testid="app-lock-on" onClick={async () => {
          setBusy(true)
          try { const id = await createPasskey(); await prefsStore.updatePrefs({ appLock: true, appLockCredId: id }); store.toast('App lock is on') } catch { store.toast("The passkey wasn't created") }
          setBusy(false)
        }}><Icon name="fingerprint" size={18} /><span>Turn on app lock</span></button>
      )}
    </div>
  )
}

/** Covers the app until the passkey is confirmed (or the vault PIN, as a fallback). */
export function AppLockGate() {
  const prefs = prefsStore.usePrefs()
  const [unlocked, setUnlocked] = useState(false)
  const [pin, setPin] = useState('')
  const hiddenAt = useRef(0)
  const hasVault = store.useStore((s) => !!s.vaultMaterial)
  useEffect(() => {
    const on = () => {
      if (document.visibilityState === 'hidden') hiddenAt.current = Date.now()
      else if (hiddenAt.current && Date.now() - hiddenAt.current > 5 * 60_000) setUnlocked(false)
    }
    document.addEventListener('visibilitychange', on)
    return () => document.removeEventListener('visibilitychange', on)
  }, [])
  if (!prefs.appLock || unlocked) return null
  const unlock = async () => { if (await checkPasskey(prefs.appLockCredId)) setUnlocked(true) }
  return (
    <div className="applock" data-testid="app-lock">
      <div className="panel">
        <Icon name="fingerprint" size={48} />
        <h2>MyKeep is locked</h2>
        <button type="button" className="btn primary" autoFocus onClick={() => void unlock()}>Unlock</button>
        {hasVault && (
          <form style={{ marginTop: 16 }} onSubmit={async (e) => { e.preventDefault(); if (await store.unlockVault(pin)) setUnlocked(true); else store.toast('Wrong PIN') }}>
            <label className="field"><span>Or your vault PIN</span><input className="input" type="password" inputMode="numeric" value={pin} onChange={(e) => setPin(e.target.value)} /></label>
          </form>
        )}
      </div>
    </div>
  )
}

// ---------------- Cross-device clipboard ----------------
export function ClipboardPanel() {
  const [text, setText] = useState('')
  const clip = prefsStore.clipboardNote()
  return (
    <div className="panel" data-testid="clipboard-panel">
      <h3>Cross-device clipboard</h3>
      <p className="muted">Send text to your phone: it goes into a synced Clipboard note, and MyKeep on your other devices offers to copy it.</p>
      <textarea className="input" rows={3} value={text} placeholder="Paste or type text to send" data-testid="clip-text" onChange={(e) => setText(e.target.value)} />
      <div className="row" style={{ gap: 8, flexWrap: 'wrap', marginTop: 8 }}>
        <button type="button" className="btn" data-testid="clip-send" disabled={!text.trim()} onClick={async () => { await prefsStore.sendClip(text); setText(''); store.toast('Sent to your devices') }}><Icon name="clipboard" size={18} /><span>Send to my devices</span></button>
        <button type="button" className="btn text" onClick={async () => {
          try { const t = await navigator.clipboard.readText(); if (t.trim()) { await prefsStore.sendClip(t); store.toast('Clipboard sent to your devices') } else store.toast('The clipboard is empty') } catch { store.toast("The browser didn't allow reading the clipboard") }
        }}>Send what I copied</button>
      </div>
      {clip && latestClip(clip.body) && <p className="muted small">Latest: {latestClip(clip.body)!.header}</p>}
    </div>
  )
}

/** Offers the newest clip sent from another device, once. */
export function ClipboardBanner() {
  const notes = store.useNotes()
  const prefs = prefsStore.usePrefs()
  const note = notes.find((n) => n.sourceFingerprint === 'clipboard' && !n.isTrashed && !isPrivate(n))
  const clip = note ? latestClip(note.body) : null
  const me = prefsStore.deviceName()
  if (!clip || clip.header === prefs.lastClipSeen || clip.header.startsWith(`From ${me} `)) return null
  const seen = () => void prefsStore.updatePrefs({ lastClipSeen: clip.header })
  return (
    <div className="toasts" style={{ bottom: 96 }}>
      <div className="toast clip-banner" data-testid="clip-banner">
        <span style={{ flex: 1 }}>{clip.header.replace(/^From /, 'Clip from ')}: “{clip.text.slice(0, 60)}{clip.text.length > 60 ? '…' : ''}”</span>
        <button type="button" className="btn text" onClick={() => { void copyText(clip.text, 'Copied'); seen() }}>Copy</button>
        <button type="button" className="btn text" onClick={seen}>Dismiss</button>
      </div>
    </div>
  )
}

// ---------------- Floating quick note ----------------
interface DocPip { requestWindow(o: { width: number; height: number }): Promise<Window> }

/** A small always-on-top window for jotting (Document Picture-in-Picture; a popup elsewhere). */
export async function openFloatingNote() {
  const dpip = (window as unknown as { documentPictureInPicture?: DocPip }).documentPictureInPicture
  const w = dpip ? await dpip.requestWindow({ width: 340, height: 380 }).catch(() => null) : window.open('', 'mykeep-floating', 'width=340,height=380')
  if (!w) { store.toast("The floating note couldn't open"); return }
  const dark = document.documentElement.dataset.theme === 'dark'
  w.document.title = 'MyKeep quick note'
  w.document.body.innerHTML = `
    <style>
      body { margin: 0; font: 15px system-ui, sans-serif; background: ${dark ? '#22201D' : '#FFFDF9'}; color: ${dark ? '#F2ECE2' : '#1F1D1A'}; display: flex; flex-direction: column; height: 100vh; }
      input, textarea { font: inherit; color: inherit; background: transparent; border: 0; outline: none; padding: 10px 12px; }
      input { font-weight: 600; font-size: 17px; border-bottom: 1px solid ${dark ? '#3E3A33' : '#E3DACB'}; }
      textarea { flex: 1; resize: none; }
      .bar { display: flex; gap: 8px; padding: 8px; align-items: center; }
      button { font: inherit; border: 0; border-radius: 999px; padding: 8px 16px; background: #C2593F; color: #fff; cursor: pointer; }
      span { flex: 1; font-size: 13px; opacity: .7; }
    </style>
    <input id="t" placeholder="Title" aria-label="Title">
    <textarea id="b" placeholder="Take a note…" aria-label="Note"></textarea>
    <div class="bar"><span id="s">Saved notes go to MyKeep</span><button id="save">Save</button></div>`
  const $ = (id: string) => w.document.getElementById(id) as HTMLInputElement
  $('b').focus()
  const save = async () => {
    const title = $('t').value.trim(), body = $('b').value.trim()
    if (!title && !body) return
    const n = await store.createNote({ title, body })
    $('t').value = ''; $('b').value = ''
    $('s').textContent = `Saved “${noteTitle(n)}”`
    $('b').focus()
  }
  $('save').addEventListener('click', () => void save())
  w.document.addEventListener('keydown', (e) => { if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') void save() })
}
