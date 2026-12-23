import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { getGoogleImagesKey } from '../domain/webImages'
import { DEFAULT_PARAMS } from '../kdf'
import { newNote } from '../model'
import { buildBundle } from '../sync/bundle'
import * as keySync from './keySync'
import * as vault from './keyVault'

const FAST_PARAMS = { memoryKiB: 1024, iterations: 1, parallelism: 1 }

describe('v1.73.0 Opt-in end-to-end encrypted AI key sync', () => {
  beforeEach(() => {
    localStorage.clear()
    vault.deleteKey()
    vault.setOnSyncableChange(null)
    keySync.resetSyncStateForTests()
  })

  afterEach(() => {
    vault.setOnSyncableChange(null)
    vault.deleteKey()
    keySync.resetSyncStateForTests()
    localStorage.clear()
  })

  it('decrypts the shared cross-platform testdata/ai-key-sync-vector.json and rejects tampering/downgrades', async () => {
    const raw = readFileSync(resolve(__dirname, '../../../testdata/ai-key-sync-vector.json'), 'utf8')
    const vec = JSON.parse(raw)
    const env = keySync.parseEnvelope(vec.envelope)
    expect(env).not.toBeNull()

    const opened = await keySync.openSyncEnvelope(env!, vec.passphrase)
    expect(opened).not.toBeNull()
    expect(opened!.provider).toBe(vec.expected.provider)
    expect(opened!.apiKey).toBe(vec.expected.apiKey)
    expect(opened!.backupKey).toBe(vec.expected.backupKey)
    expect(opened!.model).toBe(vec.expected.model)
    expect(opened!.efforts).toEqual(vec.expected.efforts)
    expect(opened!.serperKey).toBe(vec.expected.serperKey)
    expect(opened!.savedAt).toBe(vec.expected.savedAt)

    // Wrong passphrase fails
    expect(await keySync.openSyncEnvelope(env!, 'wrong-passphrase-123')).toBeNull()
    expect(await keySync.openSyncEnvelope(env!, '')).toBeNull()

    // Tampered ciphertext fails AES-GCM auth
    const last = env!.ciphertext.slice(-1)
    const tampered = { ...env!, ciphertext: env!.ciphertext.slice(0, -1) + (last === 'A' ? 'B' : 'A') }
    expect(await keySync.openSyncEnvelope(tampered, vec.passphrase)).toBeNull()

    // Outer/inner provider mismatch rejected
    expect(await keySync.openSyncEnvelope({ ...env!, provider: 'openai' }, vec.passphrase)).toBeNull()

    // PBKDF2 downgrade and unsealed plaintext rejected
    expect(keySync.parseEnvelope({ ...vec.envelope, kdf: 'pbkdf2$100000$AAAAAAAAAAAAAAAAAAAAAA==' })).toBeNull()
    expect(await keySync.openSyncEnvelope({ ...env!, kdf: 'pbkdf2$100000$AAAAAAAAAAAAAAAAAAAAAA==' }, vec.passphrase)).toBeNull()
    expect(keySync.parseEnvelope({ ...vec.envelope, ciphertext: '{"v":1,"provider":"gemini","apiKey":"plain"}' })).toBeNull()
    expect(await keySync.openSyncEnvelope({ ...env!, ciphertext: '{"v":1,"provider":"gemini","apiKey":"plain"}' }, vec.passphrase)).toBeNull()
  })

  it('round-trips DEFAULT_PARAMS Argon2id + AES-GCM and enforces >= 8 char passphrase with zero plaintext leakage', async () => {
    const payload: keySync.AiKeySyncPayload = {
      v: 1,
      provider: 'openai',
      apiKey: 'sk-proj-roundtrip-secret-key-987654',
      backupKey: null,
      model: 'gpt-5',
      efforts: { 'openai:gpt-5': 'high' },
      serperKey: 'serper-web-secret-321',
      savedAt: 1_760_000_000_000,
    }
    await expect(keySync.sealSyncEnvelope(payload, '1234567', 'Chrome', FAST_PARAMS)).rejects.toThrow(/8 characters/)

    const env = await keySync.sealSyncEnvelope(payload, 'unicode-päss-2026!', 'Chrome on Windows', DEFAULT_PARAMS, 1_760_000_444_000)
    const serialized = JSON.stringify(env)
    expect(serialized).not.toContain(payload.apiKey)
    expect(serialized).not.toContain('serper-web-secret-321')
    expect(serialized).not.toContain('unicode-päss')

    const parsed = keySync.parseEnvelope(JSON.parse(serialized))!
    const opened = await keySync.openSyncEnvelope(parsed, 'unicode-päss-2026!')
    expect(opened).toEqual(payload)
  })

  it('imports synced payload into keyVault, keeps transient passphrase in memory only, and fires syncable-change hooks', async () => {
    let changeCount = 0
    vault.setOnSyncableChange(() => { changeCount++ })

    const payload: keySync.AiKeySyncPayload = {
      v: 1,
      provider: 'gemini',
      apiKey: 'AIzaSyImportedWebKey123456',
      backupKey: 'AIzaSyImportedBackupKey789',
      model: 'gemini-2.5-pro',
      efforts: { 'gemini:gemini-2.5-pro': 'high' },
      serperKey: 'serper-imported-999',
      savedAt: 1_760_000_000_000,
    }
    await vault.importFromSyncPayload(payload, 'web-sync-pass-2026')
    expect(vault.getSessionPassphrase()).toBe('web-sync-pass-2026')
    expect(vault.config()?.apiKey).toBe('AIzaSyImportedWebKey123456')
    expect(vault.config()?.backupKey).toBe('AIzaSyImportedBackupKey789')
    expect(getGoogleImagesKey()).toBe('serper-imported-999')
    // Passphrase must NEVER appear in localStorage!
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i)!
      expect(localStorage.getItem(k)).not.toContain('web-sync-pass-2026')
    }

    const snap = vault.snapshotForSync()!
    expect(snap.apiKey).toBe('AIzaSyImportedWebKey123456')
    expect(snap.backupKey).toBe('AIzaSyImportedBackupKey789')
    expect(snap.efforts['gemini:gemini-2.5-pro']).toBe('high')

    vault.setModel('gemini-flash-latest')
    vault.setEffort('gemini', 'gemini-flash-latest', 'low')
    expect(changeCount).toBe(2)

    // Locking clears sessionPassphrase immediately
    vault.lock()
    expect(vault.getSessionPassphrase()).toBeNull()
    expect(vault.snapshotForSync()).toBeNull()
  })

  it('tracks remote state transitions, dismissal, cross-tab storage sync, and never leaks keys into mykeep_vault.json', async () => {
    const env = await keySync.sealSyncEnvelope(
      {
        provider: 'gemini',
        apiKey: 'AIzaSyNeverInNotesBundle123',
        backupKey: 'AIzaSyNeverInNotesBackup456',
        model: 'gemini-flash-latest',
        efforts: {},
        serperKey: 'serper-never-in-bundle',
        savedAt: 1000,
      },
      'cross-tab-pass-2026',
      'Pixel 9',
      FAST_PARAMS,
      2000,
    )
    keySync.setRemoteEnvelope(env)
    expect(keySync.hasImportableRemote(keySync.getSyncState(), false)).toBe(true)
    expect(keySync.hasNewerRemote(keySync.getSyncState(), true)).toBe(true)

    keySync.dismissRemoteEnvelope(2000)
    expect(keySync.hasNewerRemote(keySync.getSyncState(), true)).toBe(false)

    // Cross-tab storage event updates local sync state live
    const newer = { ...env, updatedAt: 5000 }
    localStorage.setItem('mykeep-ai-sync-v1', JSON.stringify({
      syncEnabled: true,
      lastSyncedAt: 2000,
      remoteEnvelope: newer,
      pendingUpload: null,
      pendingDeleteRemote: false,
      dismissedRemoteAt: 2000,
    }))
    window.dispatchEvent(new StorageEvent('storage', { key: 'mykeep-ai-sync-v1' }))
    expect(keySync.getSyncState().remoteEnvelope?.updatedAt).toBe(5000)
    expect(keySync.hasNewerRemote(keySync.getSyncState(), true)).toBe(true)

    // Assert mykeep_vault.json bundle builder NEVER includes any AI key / backup / Serper / sync state
    const bundleJson = JSON.stringify(buildBundle([newNote({ title: 'Hello', body: 'World' })], [], null, []))
    expect(bundleJson).not.toContain('AIzaSyNeverInNotesBundle123')
    expect(bundleJson).not.toContain('AIzaSyNeverInNotesBackup456')
    expect(bundleJson).not.toContain('serper-never-in-bundle')
    expect(bundleJson).not.toContain('mykeep_ai_key')
  })
})
