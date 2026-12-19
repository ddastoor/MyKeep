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
