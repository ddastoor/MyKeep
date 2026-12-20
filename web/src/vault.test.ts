import { describe, expect, it } from 'vitest'
import * as vault from './vault'
import fixture from './vault.fixture.json'

describe('vault crypto matches the Android app', () => {
  it('opens a key wrapped and text sealed by Java (VaultCrypto.kt)', async () => {
    const key = await vault.openVault({ keySalt: fixture.salt, wrappedKey: fixture.wrapped }, '2468')
    expect(key).not.toBeNull()
    expect(await vault.open(fixture.sealed, key)).toBe('Héllo vault ✓ ₹')
  })
  it('rejects a wrong PIN', async () => {
    expect(await vault.openVault({ keySalt: fixture.salt, wrappedKey: fixture.wrapped }, '1111')).toBeNull()
  })
  it('round-trips seal/open and leaves empty strings alone', async () => {
    const { material, key } = await vault.createVault('9999')
    const k2 = await vault.openVault(material, '9999')
    const s = await vault.seal('secret', key)
    expect(s.startsWith('mkv1:')).toBe(true)
    expect(await vault.open(s, k2)).toBe('secret')
    expect(await vault.seal('', key)).toBe('')
    expect(await vault.open('plain', null)).toBe('plain')
    expect(await vault.open(s, null)).toBeNull()
  })
  it('protects a sensitive note with its own password', async () => {
    const p = await vault.protectNote('hunter22')
    expect(p.stored).toContain('|mkv1:')
    expect(await vault.openSensitive(p.stored, 'hunter22')).not.toBeNull()
    expect(await vault.openSensitive(p.stored, 'nope')).toBeNull()
  })
})

describe('vault recovery kit', () => {
  it('makes 24-character codes from the shared alphabet', () => {
    const code = vault.newRecoveryCode()
    expect(code).toMatch(/^([A-HJ-NP-Z2-9]{4}-){5}[A-HJ-NP-Z2-9]{4}$/)
    expect(vault.normalizeRecoveryCode(code.toLowerCase().replace(/-/g, ' '))).toBe(code.replace(/-/g, ''))
    expect(vault.normalizeRecoveryCode('ABCD-EFGH')).toBeNull()
    expect(vault.normalizeRecoveryCode('O'.repeat(24))).toBeNull()
  })
  it('opens the vault with the code and keeps the kit when the PIN changes', async () => {
    const { material, key } = await vault.createVault('1234')
    const code = vault.newRecoveryCode()
    const withKit = { ...material, ...(await vault.wrapRecovery(key, code, 1000)) }
    expect(vault.hasRecovery(withKit)).toBe(true)
    const opened = await vault.openWithRecovery(withKit, code.toLowerCase())
    expect(opened).not.toBeNull()
    const sealed = await vault.seal('secret', key)
    expect(await vault.open(sealed, opened)).toBe('secret')
    expect(await vault.openWithRecovery(withKit, vault.newRecoveryCode())).toBeNull()
    const repinned = await vault.wrapVault(opened!, '5555', withKit)
    expect(repinned.recoveryWrappedKey).toBe(withKit.recoveryWrappedKey)
    expect(await vault.openVault(repinned, '5555')).not.toBeNull()
  })
  it('takes the newer kit from another device', () => {
    const base = { keySalt: 's', wrappedKey: 'w' }
    const a = { ...base, recoverySalt: 'a', recoveryWrappedKey: 'a', recoveryCreatedAt: 1 }
    const b = { ...base, recoverySalt: 'b', recoveryWrappedKey: 'b', recoveryCreatedAt: 2 }
    expect(vault.vaultRecoveryIsNewer(b, a)).toBe(true)
    expect(vault.vaultRecoveryIsNewer(a, b)).toBe(false)
    expect(vault.vaultRecoveryIsNewer(a, base)).toBe(true)
    expect(vault.vaultRecoveryIsNewer(base, a)).toBe(false)
  })
})

describe('recovery vector shared with Android (testdata/vault-recovery-vector.json)', () => {
  it('opens the shared vector', async () => {
    const v = (await import('../../testdata/vault-recovery-vector.json')).default
    const key = await vault.openWithRecovery({ keySalt: '', wrappedKey: '', recoverySalt: v.recoverySalt, recoveryWrappedKey: v.recoveryWrappedKey }, v.code)
    expect(await vault.open(v.sealed, key)).toBe(v.plain)
  })
})
