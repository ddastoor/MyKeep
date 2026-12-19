// Old PBKDF2-wrapped keys are wrapped again with Argon2id on the next successful unlock, without
// re-encrypting anything and without moving a note's edit time (so sync never sees it as an edit).
import { beforeAll, describe, expect, it } from 'vitest'
import * as store from './store'
import * as db from './db'
import * as vault from './vault'
import { newNote } from './model'
import vectors from '../../testdata/kdf-vectors.json'
import fixture from './vault.fixture.json'

describe('upgrading PBKDF2 keys to Argon2id', () => {
  beforeAll(async () => { await store.init() })

  it('re-wraps a PBKDF2 vault key on unlock and the same key still opens old notes', async () => {
    await store.setVaultMaterial({ keySalt: fixture.salt, wrappedKey: fixture.wrapped })
    expect(await store.unlockVault('1111')).toBe(false)
    expect(store.getState().vaultMaterial?.keySalt).toBe(fixture.salt)
    expect(await store.unlockVault('2468')).toBe(true)
    const m = store.getState().vaultMaterial!
    expect(m.keySalt.startsWith('argon2id$v=19$m=19456,t=2,p=1$')).toBe(true)
    expect(await db.kvGet('vault')).toEqual(m)
    // Same vault key: the Java-sealed text opens with the re-wrapped copy.
    expect(await vault.open(fixture.sealed, await vault.openVault(m, '2468'))).toBe('Héllo vault ✓ ₹')
    store.lockVault()
    expect(await store.unlockVault('2468')).toBe(true)
    expect(store.getState().vaultMaterial).toEqual(m) // already current: left alone
    store.lockVault()
  })

  it('re-wraps a PBKDF2 sensitive note on open, keeping its text and edit time', async () => {
    const v = vectors.legacySensitive
    const note = { ...newNote({ title: '', body: v.sealed, noteType: 'TEXT' }), sensitiveKey: v.stored, updatedAt: 1234 }
    await db.putNote(note)
    await store.init()
    expect(await store.openSensitiveNote(note.id, 'wrong!')).toBe(false)
    expect(await store.openSensitiveNote(note.id, v.password)).toBe(true)
    const stored = store.getState().stored.find((n) => n.id === note.id)!
    expect(stored.sensitiveKey!.startsWith('argon2id$')).toBe(true)
    expect(stored.updatedAt).toBe(1234)
    expect(stored.body).toBe(v.sealed)
    const saved = (await db.getAll()).notes.find((n) => n.id === note.id)!
    expect(saved.sensitiveKey).toBe(stored.sensitiveKey)
    store.closeSensitiveNote(note.id)
    expect(await store.openSensitiveNote(note.id, v.password)).toBe(true)
    expect(store.getState().opened[note.id]?.body).toBe(v.plain)
  })
})
