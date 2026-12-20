import { useState } from 'react'
import * as store from '../store'
import * as drive from '../sync/drive'
import { Icon } from './Icon'
import { VersionChip } from './common'

/**
 * First-launch screen, like the Android app's: sign in with Google so notes sync through Drive,
 * or use MyKeep in this browser without an account (sign in later from Sync).
 */
export function SignInScreen() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const signIn = async () => {
    setBusy(true)
    setError(null)
    try {
      await drive.signIn(true)
      await store.updateSettings({ signInPromptDone: true })
      void drive.syncNow()
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e))
    } finally {
      setBusy(false)
    }
  }
  return (
    <main className="signin-screen" data-testid="sign-in-screen">
      <div className="signin-card">
        <img src={`${import.meta.env.BASE_URL}icon-192.png`} alt="" width={96} height={96} className="signin-logo" />
        <h1>Welcome to MyKeep</h1>
        <p className="signin-lede">Sign in with your Google account to keep your notes backed up privately in your Google Drive and synced with the MyKeep phone app.</p>
        <button type="button" className="btn primary signin-google" data-testid="google-sign-in" disabled={busy} onClick={() => void signIn()}>
          <Icon name="account" size={20} /><span>{busy ? 'Waiting for Google…' : 'Sign in with Google'}</span>
        </button>
        {error && <p className="error-text" role="alert" data-testid="sign-in-error">{error}</p>}
        <button type="button" className="btn text" data-testid="skip-sign-in" onClick={() => void store.updateSettings({ signInPromptDone: true })}>Use without an account</button>
        <p className="muted small">Notes are always kept in this browser. MyKeep only sees files it creates in your Drive.</p>
        <p className="signin-version"><VersionChip /></p>
      </div>
    </main>
  )
}
