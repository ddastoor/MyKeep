import { afterEach, describe, expect, it } from 'vitest'
import * as store from '../store'
import { triggerManualSync } from './drive'

describe('triggerManualSync (v1.70.0 pull-to-sync & top-right parity)', () => {
  const origOnLine = Object.getOwnPropertyDescriptor(Navigator.prototype, 'onLine')

  afterEach(() => {
    if (origOnLine) Object.defineProperty(Navigator.prototype, 'onLine', origOnLine)
    store.getState().toasts.forEach((t) => store.dismissToast(t.id))
  })

  it('reports offline cleanly without touching Google Sign-In', async () => {
    Object.defineProperty(Navigator.prototype, 'onLine', { configurable: true, get: () => false })
    const res = await triggerManualSync()
    expect(res).toBe('offline')
    expect(store.getState().toasts.some((t) => t.message.includes('offline'))).toBe(true)
  })

  it('prompts sign-in with 1-tap Sync callback when signed out', async () => {
    Object.defineProperty(Navigator.prototype, 'onLine', { configurable: true, get: () => true })
    let openedSync = false
    const res = await triggerManualSync({ onOpenSync: () => { openedSync = true } })
    expect(res).toBe('signin')
    const toast = store.getState().toasts.find((t) => t.message.includes('Sign in to Google Drive to sync'))
    expect(toast).toBeTruthy()
    expect(toast?.action?.label).toBe('Sync')
    toast?.action?.run()
    expect(openedSync).toBe(true)
  })
})
