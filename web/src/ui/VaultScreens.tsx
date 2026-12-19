import { useState } from 'react'
import * as store from '../store'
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
  const [dialog, setDialog] = useState<null | 'unlock' | 'setup' | 'change'>(null)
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
              <button type="button" className="btn" onClick={() => setDialog('change')}>Change PIN</button>
              <button type="button" className="btn primary" onClick={() => store.lockVault()}>Lock now</button>
            </>
          ) : (
            <button type="button" className="btn primary" data-testid="vault-unlock" onClick={() => setDialog(material ? 'unlock' : 'setup')}>{material ? 'Unlock' : 'Set up PIN'}</button>
          )}
        </div>
        <p className="muted small">Locked notes are encrypted with AES-256 and synced encrypted. The PIN never leaves this device. The same PIN opens them in the Android app.</p>
      </div>
      {unlocked && <NotesView mode="vault" query={query} dark={dark} />}
      {dialog === 'unlock' && <PinDialog mode="unlock" onClose={() => setDialog(null)} onSubmit={async (p) => { if (await store.unlockVault(p)) { setDialog(null); return null } return 'Wrong PIN' }} />}
      {dialog === 'setup' && <PinDialog mode="setup" onClose={() => setDialog(null)} onSubmit={async (p) => { const r = await store.setupVault(p); if (r === 'ok') { setDialog(null); store.toast('Vault PIN set'); return null } return 'This PIN does not match the vault set up on your other device' }} />}
      {dialog === 'change' && (oldPin == null
        ? <PinDialog mode="unlock" onClose={() => setDialog(null)} onSubmit={async (p) => { setOldPin(p); return null }} />
        : <PinDialog mode="setup" onClose={() => { setDialog(null); setOldPin(null) }} onSubmit={async (p) => { const ok = await store.changeVaultPin(oldPin, p); setOldPin(null); setDialog(null); store.toast(ok ? 'Vault PIN changed' : 'The current PIN was wrong'); return null }} />)}
    </div>
  )
}
