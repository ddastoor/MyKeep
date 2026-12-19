import { describe, expect, it } from 'vitest'
import { AUTO_SYNC, retryDelayMs, syncOverview } from './reliability'

// Same cases as Android's AutoSyncTest, so both apps behave and read alike.
describe('automatic sync', () => {
  it('waits a few seconds after an edit and pulls every two minutes', () => {
    expect(AUTO_SYNC.editDelayMs).toBe(3_000)
    expect(AUTO_SYNC.foregroundPullMs).toBe(120_000)
  })

  it('backs off 5s, 10s, 20s… up to 5 minutes', () => {
    expect(retryDelayMs(0)).toBe(0)
    expect(retryDelayMs(1)).toBe(5_000)
    expect(retryDelayMs(2)).toBe(10_000)
    expect(retryDelayMs(3)).toBe(20_000)
    expect(retryDelayMs(7)).toBe(300_000)
    expect(retryDelayMs(1000)).toBe(300_000)
  })

  const base = { connected: true, syncing: false, online: true, pending: 0, failed: false }
  it('says synced, syncing, pending, offline, failed, sign in or off', () => {
    expect(syncOverview({ ...base, connected: false, pending: 3 })).toEqual({ state: 'off', label: 'Sync is off' })
    expect(syncOverview(base)).toEqual({ state: 'synced', label: 'Synced' })
    expect(syncOverview({ ...base, syncing: true, pending: 2 })).toEqual({ state: 'syncing', label: 'Syncing…' })
    expect(syncOverview({ ...base, pending: 1 })).toEqual({ state: 'pending', label: '1 change waiting to sync' })
    expect(syncOverview({ ...base, online: false, pending: 2 })).toEqual({ state: 'offline', label: "Offline: 2 changes waiting, syncs when you're back online" })
    expect(syncOverview({ ...base, online: false })).toEqual({ state: 'offline', label: 'Offline' })
    expect(syncOverview({ ...base, failed: true, pending: 2 })).toEqual({ state: 'failed', label: 'Sync failed, retrying (2 changes waiting)' })
    expect(syncOverview({ ...base, needsSignIn: true, online: false, pending: 1 })).toEqual({ state: 'signin', label: 'Sign in again to sync (1 change waiting)' })
  })
})
