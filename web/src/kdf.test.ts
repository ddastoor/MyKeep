import { describe, expect, it } from 'vitest'
import * as kdf from './kdf'
import * as vault from './vault'
import { decryptExport } from './domain/secureExport'
// Shared with the Android app (KdfVectorsTest.kt), made with the reference Argon2 C library.
import vectors from '../../testdata/kdf-vectors.json'

const hex = (b: Uint8Array) => Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('')
const fast: kdf.KdfParams = { memoryKiB: 64, iterations: 1, parallelism: 1 }

describe('Argon2id key derivation matches Android and the reference implementation', () => {
  for (const v of vectors.argon2id) {
    it(`argon2id m=${v.memoryKiB} t=${v.iterations} p=${v.parallelism} "${v.password}"`, async () => {
      const params = { memoryKiB: v.memoryKiB, iterations: v.iterations, parallelism: v.parallelism }
      expect(hex(await kdf.argon2id(v.password, vault.b64decode(v.salt), params))).toBe(v.key)
      expect(hex(await kdf.derive(v.password, kdf.formatSpec(params, vault.b64decode(v.salt))))).toBe(v.key)
    })
  }
  for (const v of vectors.pbkdf2) {
    it(`legacy PBKDF2 ${v.iterations} "${v.password}"`, async () => {
      expect(hex(await kdf.derive(v.password, v.salt, v.iterations))).toBe(v.key)
    })
  }
  it('opens a vault key wrapped with Argon2id', async () => {
    const key = await vault.openVault({ keySalt: vectors.vault.keySalt, wrappedKey: vectors.vault.wrappedKey }, vectors.vault.pin)
    expect(await vault.open(vectors.vault.sealed, key)).toBe(vectors.vault.plain)
    expect(await vault.openVault({ keySalt: vectors.vault.keySalt, wrappedKey: vectors.vault.wrappedKey }, '0000')).toBeNull()
    expect(vault.vaultNeedsRewrap({ keySalt: vectors.vault.keySalt, wrappedKey: '' })).toBe(false)
  })
  it('opens sensitive notes protected with Argon2id and with PBKDF2', async () => {
    for (const v of [vectors.sensitive, vectors.legacySensitive]) {
      const key = await vault.openSensitive(v.stored, v.password)
      expect(await vault.open(v.sealed, key)).toBe(v.plain)
      expect(await vault.openSensitive(v.stored, 'wrong!')).toBeNull()
    }
    expect(vault.sensitiveNeedsRewrap(vectors.sensitive.stored)).toBe(false)
    expect(vault.sensitiveNeedsRewrap(vectors.legacySensitive.stored)).toBe(true)
  })
  it('opens password-protected exports made with Argon2id and with PBKDF2', async () => {
    for (const v of [vectors.secureExport, vectors.legacySecureExport]) {
      expect(await decryptExport(v.file, v.password)).toBe(v.plain)
      expect(await decryptExport(v.file, 'wrong password')).toBeNull()
    }
  })
  it('the PIN hash format is the same Argon2id', async () => {
    const v = vectors.pinHash
    const [, , params, digest] = v.hash.split('$')
    const p = kdf.parseParams(params)!
    expect(hex(await kdf.argon2id(v.pin, new TextEncoder().encode(v.saltHex), p))).toBe(digest)
  })
})

describe('KDF specs', () => {
  it('formats, parses and tells current from legacy', () => {
    const spec = kdf.newSpec()
    expect(spec).toMatch(/^argon2id\$v=19\$m=19456,t=2,p=1\$[A-Za-z0-9+/]{22}==$/)
    expect(kdf.isCurrent(spec)).toBe(true)
    expect(kdf.isCurrent(kdf.newSpec(fast))).toBe(false)
    expect(kdf.isCurrent('DkWh3XAh5wG+eJxOQkQTzw==')).toBe(false)
    expect(kdf.parseSpec('DkWh3XAh5wG+eJxOQkQTzw==')?.kind).toBe('pbkdf2')
  })
  it('rejects damaged or absurd specs', async () => {
    for (const bad of ['argon2id$v=16$m=19456,t=2,p=1$AAAA', 'argon2id$v=19$m=99999999,t=2,p=1$AAAA', 'argon2id$v=19$m=19456,t=-2,p=1$AAAA', 'argon2i$v=19$m=19456,t=2,p=1$AAAA', 'argon2id$v=19$m=19456$AAAA']) {
      expect(kdf.parseSpec(bad)).toBeNull()
      await expect(kdf.derive('x', bad)).rejects.toThrow()
    }
  })
  it('new vaults and sensitive notes use Argon2id; old ones still open', async () => {
    const { material, key } = await vault.createVault('9999')
    expect(material.keySalt.startsWith('argon2id$')).toBe(true)
    const s = await vault.seal('secret', key)
    expect(await vault.open(s, await vault.openVault(material, '9999'))).toBe('secret')
    const p = await vault.protectNote('hunter22')
    expect(p.stored.startsWith('argon2id$')).toBe(true)
    // The existing Java-made fixture (PBKDF2) is covered in vault.test.ts.
  })
})
