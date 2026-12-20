import { useState } from 'react'
import * as store from '../store'
import { formatRecoveryCode, hasRecovery, normalizeRecoveryCode } from '../vault'
import { Icon } from './Icon'
import { Dialog } from './common'
import { NotesView } from './NotesView'

export function PinDialog({ mode, onClose, onSubmit }: { mode: 'unlock' | 'setup'; onClose: () => void; onSubmit: (pin: string) => Promise<string | null> }) {
  const [pin, setPin] = useState('')
  const [first, setFirst] = useState<string | null>(null)
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState(false)
  const title = mode === 'setup' ? (first ? 'Confirm your PIN' : 'Choose a vault PIN') : 'Unlock the vault'
  const submit = async (value = pin) => {
    if (value.length < 4) { setErr('Use 4 to 6 digits'); return }
    if (mode === 'setup' && !first) { setFirst(value); setPin(''); setErr(''); return }
    if (mode === 'setup' && first !== value) { setErr("PINs don't match. Try again."); setFirst(null); setPin(''); return }
    setBusy(true)
    const e = await onSubmit(value)
    setBusy(false)
    if (e) { setErr(e); setPin('') }
  }
  const press = (d: string) => { if (pin.length < 6) { const v = pin + d; setPin(v); setErr('') } }
  return (
    <Dialog title={title} onClose={onClose} testId="pin-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={busy || pin.length < 4} onClick={() => void submit()} data-testid="pin-submit">{busy ? 'Checking…' : mode === 'setup' && !first ? 'Next' : 'OK'}</button>
    </>}>
      <p className="muted" style={{ marginTop: 0 }}>
        {mode === 'setup' ? 'If you already set a PIN in the Android app, use the same one so locked notes open here too.' : 'Enter the vault PIN you use in MyKeep.'}
      </p>
      <input className="input" type="password" inputMode="numeric" autoComplete="off" maxLength={6} value={pin} autoFocus aria-label="PIN" data-testid="pin-input"
        onChange={(e) => { setPin(e.target.value.replace(/\D/g, '').slice(0, 6)); setErr('') }}
        onKeyDown={(e) => { if (e.key === 'Enter') void submit() }} style={{ textAlign: 'center', fontSize: 22, letterSpacing: 8 }} />
      <div className="pin-dots" aria-hidden="true">{Array.from({ length: 6 }, (_, i) => <span key={i} className={i < pin.length ? 'on' : ''} />)}</div>
      <div className="pin-pad">
        {['1', '2', '3', '4', '5', '6', '7', '8', '9', '', '0', '⌫'].map((d, i) => d === '' ? <span key={i} /> : (
          <button key={i} type="button" aria-label={d === '⌫' ? 'Delete digit' : d} onClick={() => (d === '⌫' ? setPin(pin.slice(0, -1)) : press(d))}>{d}</button>
        ))}
      </div>
      {err && <p className="error-text" role="alert">{err}</p>}
    </Dialog>
  )
}

export function PasswordDialog({ title, message, confirm, onClose, onSubmit }: { title: string; message: string; confirm?: boolean; onClose: () => void; onSubmit: (pw: string) => Promise<string | null> }) {
  const [pw, setPw] = useState('')
  const [pw2, setPw2] = useState('')
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState(false)
  const submit = async () => {
    if (confirm && pw !== pw2) { setErr("Passwords don't match"); return }
    setBusy(true)
    const e = await onSubmit(pw)
    setBusy(false)
    if (e) setErr(e)
  }
  return (
    <Dialog title={title} onClose={onClose} testId="password-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={busy || !pw} onClick={() => void submit()} data-testid="password-submit">{busy ? 'Checking…' : 'OK'}</button>
    </>}>
      <p className="muted" style={{ marginTop: 0 }}>{message}</p>
      <label className="field"><span>Password</span>
        <input className="input" type="password" value={pw} autoFocus data-testid="password-input" onChange={(e) => { setPw(e.target.value); setErr('') }} onKeyDown={(e) => { if (e.key === 'Enter' && !confirm) void submit() }} />
      </label>
      {confirm && <label className="field"><span>Confirm password</span>
        <input className="input" type="password" value={pw2} onChange={(e) => { setPw2(e.target.value); setErr('') }} onKeyDown={(e) => { if (e.key === 'Enter') void submit() }} />
      </label>}
      {err && <p className="error-text" role="alert">{err}</p>}
    </Dialog>
  )
}

export function VaultScreen({ query, dark }: { query: string; dark: boolean }) {
  const unlocked = store.useStore((s) => s.vaultUnlocked)
  const material = store.useStore((s) => s.vaultMaterial)
  const [dialog, setDialog] = useState<null | 'unlock' | 'setup' | 'change' | 'kit' | 'recover'>(null)
  const hasKit = hasRecovery(material)
  const [oldPin, setOldPin] = useState<string | null>(null)
  return (
    <div>
      <h1 className="page-title">Private vault</h1>
      <div className="panel">
        <div className="status-line">
          <Icon name={unlocked ? 'lock_open' : 'lock'} />
          <strong style={{ flex: 1 }}>{unlocked ? 'The vault is open' : material ? 'The vault is locked' : 'No vault PIN yet'}</strong>
          {unlocked ? (
            <>
              <button type="button" className="btn" data-testid="vault-recovery-kit" onClick={() => setDialog('kit')}>Recovery kit</button>
              <button type="button" className="btn" onClick={() => setDialog('change')}>Change PIN</button>
              <button type="button" className="btn primary" onClick={() => store.lockVault()}>Lock now</button>
            </>
          ) : (
            <>
              {hasKit && <button type="button" className="btn text" data-testid="vault-forgot-pin" onClick={() => setDialog('recover')}>Forgot PIN?</button>}
              <button type="button" className="btn primary" data-testid="vault-unlock" onClick={() => setDialog(material ? 'unlock' : 'setup')}>{material ? 'Unlock' : 'Set up PIN'}</button>
            </>
          )}
        </div>
        <p className="muted small">Locked notes are encrypted with AES-256 and synced encrypted. The PIN never leaves this device. The same PIN opens them in the Android app.</p>
        {material && <p className="small" data-testid="vault-kit-status">
          {hasKit
            ? <>Recovery kit made {new Date(material.recoveryCreatedAt ?? 0).toLocaleDateString()}. If you forget the PIN, its code opens the vault.</>
            : <><strong>No recovery kit yet.</strong> Without one, a forgotten PIN means your locked notes can't be opened. {unlocked ? 'Press Recovery kit to make one.' : 'Unlock the vault to make one.'}</>}
        </p>}
      </div>
      {unlocked && <NotesView mode="vault" query={query} dark={dark} />}
      {dialog === 'unlock' && <PinDialog mode="unlock" onClose={() => setDialog(null)} onSubmit={async (p) => { if (await store.unlockVault(p)) { setDialog(null); return null } return 'Wrong PIN' }} />}
      {dialog === 'setup' && <PinDialog mode="setup" onClose={() => setDialog(null)} onSubmit={async (p) => { const r = await store.setupVault(p); if (r === 'ok') { setDialog(null); store.toast('Vault PIN set'); return null } return 'This PIN does not match the vault set up on your other device' }} />}
      {dialog === 'change' && (oldPin == null
        ? <PinDialog mode="unlock" onClose={() => setDialog(null)} onSubmit={async (p) => { setOldPin(p); return null }} />
        : <PinDialog mode="setup" onClose={() => { setDialog(null); setOldPin(null) }} onSubmit={async (p) => { const ok = await store.changeVaultPin(oldPin, p); setOldPin(null); setDialog(null); store.toast(ok ? 'Vault PIN changed' : 'The current PIN was wrong'); return null }} />)}
      {dialog === 'kit' && <RecoveryKitDialog hadKit={hasKit} onClose={() => setDialog(null)} />}
      {dialog === 'recover' && <RecoverVaultDialog onClose={() => setDialog(null)} />}
    </div>
  )
}

/** The printable page of a recovery kit. */
export function recoveryKitHtml(code: string, made = new Date()): string {
  const esc = (t: string) => t.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]!))
  return `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>MyKeep vault recovery kit</title>
<style>body{font-family:system-ui,sans-serif;max-width:640px;margin:48px auto;color:#111;line-height:1.5}
.code{font:700 26px ui-monospace,monospace;letter-spacing:2px;border:2px solid #111;border-radius:8px;padding:18px;text-align:center;margin:24px 0}
.muted{color:#444}</style></head><body>
<h1>MyKeep vault recovery kit</h1>
<p class="muted">Made ${esc(made.toLocaleString())}</p>
<p>If you forget your vault PIN, open the Private vault in MyKeep (Android or web), choose <strong>Forgot PIN?</strong>, enter this code and choose a new PIN.</p>
<div class="code">${esc(code)}</div>
<ul><li>Keep this page somewhere safe and private, away from your phone.</li>
<li>Anyone with this code and access to your MyKeep data can open your locked notes.</li>
<li>Making a new kit in MyKeep makes this one stop working.</li></ul>
</body></html>`
}

function printHtml(html: string) {
  const frame = document.createElement('iframe')
  frame.style.position = 'fixed'
  frame.style.width = '0'
  frame.style.height = '0'
  frame.style.border = '0'
  document.body.appendChild(frame)
  const doc = frame.contentWindow!.document
  doc.open()
  doc.write(html)
  doc.close()
  setTimeout(() => {
    try { frame.contentWindow!.focus(); frame.contentWindow!.print() } finally { setTimeout(() => frame.remove(), 1000) }
  }, 100)
}

function RecoveryKitDialog({ hadKit, onClose }: { hadKit: boolean; onClose: () => void }) {
  const [code, setCode] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [saved, setSaved] = useState(false)
  const make = async () => {
    setBusy(true)
    const c = await store.createRecoveryKit()
    setBusy(false)
    if (!c) { store.toast('Unlock the vault first'); onClose(); return }
    setCode(c)
  }
  const download = () => {
    const blob = new Blob([`MyKeep vault recovery kit\n\nRecovery code: ${code}\n\nIf you forget your vault PIN, open the Private vault, choose "Forgot PIN?", enter this code and choose a new PIN.\nKeep it private: anyone with it and your MyKeep data can open your locked notes.\n`], { type: 'text/plain' })
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = 'MyKeep recovery kit.txt'
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 1000)
    setSaved(true)
  }
  return (
    <Dialog title="Vault recovery kit" onClose={onClose} testId="recovery-kit-dialog" footer={code
      ? <button type="button" className="btn primary" disabled={!saved} data-testid="recovery-kit-done" onClick={onClose}>{saved ? 'Done' : 'Print or save it first'}</button>
      : <>
        <button type="button" className="btn text" onClick={onClose}>Cancel</button>
        <button type="button" className="btn primary" disabled={busy} data-testid="recovery-kit-make" onClick={() => void make()}>{busy ? 'Making…' : hadKit ? 'Make a new kit' : 'Make kit'}</button>
      </>}>
      {!code ? <>
        <p style={{ marginTop: 0 }}>A recovery kit is a one-time code you print and keep somewhere safe. If you forget your PIN, the code opens the vault so you can set a new one. The code works in the Android app too.</p>
        {hadKit && <p className="error-text">Making a new kit makes your current printed code stop working.</p>}
      </> : <>
        <p style={{ marginTop: 0 }}>Your recovery code. It is shown only now, so print it or save it before you close this.</p>
        <p className="recovery-code" data-testid="recovery-code" aria-label={`Recovery code ${code.split('').join(' ')}`}>{code}</p>
        <div className="row">
          <button type="button" className="btn" data-testid="recovery-kit-print" onClick={() => { printHtml(recoveryKitHtml(code)); setSaved(true) }}><Icon name="pdf" size={18} /><span>Print</span></button>
          <button type="button" className="btn" onClick={download}><Icon name="download" size={18} /><span>Save as text</span></button>
          <button type="button" className="btn" onClick={() => { void navigator.clipboard?.writeText(code); setSaved(true); store.toast('Code copied') }}><Icon name="copy" size={18} /><span>Copy</span></button>
        </div>
      </>}
    </Dialog>
  )
}

function RecoverVaultDialog({ onClose }: { onClose: () => void }) {
  const [code, setCode] = useState('')
  const [pin, setPin] = useState('')
  const [pin2, setPin2] = useState('')
  const [err, setErr] = useState('')
  const [busy, setBusy] = useState(false)
  const submit = async () => {
    const norm = normalizeRecoveryCode(code)
    if (!norm) { setErr('A recovery code has 24 letters and digits, like ABCD-EFGH-…'); return }
    if (!/^\d{4,6}$/.test(pin)) { setErr('Choose a new PIN of 4 to 6 digits'); return }
    if (pin !== pin2) { setErr("The new PINs don't match"); return }
    setBusy(true)
    const ok = await store.recoverVault(formatRecoveryCode(norm), pin)
    setBusy(false)
    if (!ok) { setErr("That code doesn't open this vault. Check it, or use the newest kit you made."); return }
    store.toast('Vault opened. Your new PIN is set.')
    onClose()
  }
  return (
    <Dialog title="Forgot your PIN?" onClose={onClose} testId="recover-vault-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" disabled={busy || !code || !pin} data-testid="recover-submit" onClick={() => void submit()}>{busy ? 'Checking…' : 'Open vault'}</button>
    </>}>
      <p className="muted" style={{ marginTop: 0 }}>Enter the code from your printed recovery kit, then choose a new PIN.</p>
      <label className="field"><span>Recovery code</span>
        <input className="input" autoFocus autoComplete="off" spellCheck={false} value={code} data-testid="recover-code" style={{ fontFamily: 'ui-monospace, monospace', textTransform: 'uppercase' }} onChange={(e) => { setCode(e.target.value); setErr('') }} />
      </label>
      <label className="field"><span>New PIN (4 to 6 digits)</span>
        <input className="input" type="password" inputMode="numeric" autoComplete="new-password" maxLength={6} value={pin} data-testid="recover-pin" onChange={(e) => { setPin(e.target.value.replace(/\D/g, '').slice(0, 6)); setErr('') }} />
      </label>
      <label className="field"><span>Confirm new PIN</span>
        <input className="input" type="password" inputMode="numeric" autoComplete="new-password" maxLength={6} value={pin2} data-testid="recover-pin2" onChange={(e) => { setPin2(e.target.value.replace(/\D/g, '').slice(0, 6)); setErr('') }} onKeyDown={(e) => { if (e.key === 'Enter') void submit() }} />
      </label>
      {err && <p className="error-text" role="alert">{err}</p>}
    </Dialog>
  )
}
