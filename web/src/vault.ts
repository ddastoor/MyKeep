// Web port of VaultCrypto / SensitiveNotes. Byte-for-byte compatible with the Android app:
// sealed text is `mkv1:` + Base64(12-byte IV + AES-GCM ciphertext+tag), keys are wrapped with a key
// derived from the PIN or password by Argon2id (kdf.ts), or PBKDF2 for keys wrapped before that.
import * as kdf from './kdf'

export const PREFIX = 'mkv1:'
/** PBKDF2 iterations of keys wrapped before Argon2id. */
export const ITERATIONS = kdf.LEGACY_PBKDF2_ITERATIONS
const IV_BYTES = 12
const KEY_BYTES = 32

export function isSealed(value: string | null | undefined): boolean {
  return value != null && value.startsWith(PREFIX)
}

export function b64encode(bytes: Uint8Array): string {
  let s = ''
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000))
  return btoa(s)
}

export function b64decode(text: string): Uint8Array {
  const bin = atob(text)
  const out = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i)
  return out
}

function buf(u: Uint8Array): ArrayBuffer {
  return u.buffer.slice(u.byteOffset, u.byteOffset + u.byteLength) as ArrayBuffer
}

export async function importKey(raw: Uint8Array, extractable = true): Promise<CryptoKey> {
  return crypto.subtle.importKey('raw', buf(raw), { name: 'AES-GCM' }, extractable, ['encrypt', 'decrypt'])
}

export async function newVaultKey(): Promise<CryptoKey> {
  return importKey(crypto.getRandomValues(new Uint8Array(KEY_BYTES)))
}

export function newSalt(): string {
  return b64encode(crypto.getRandomValues(new Uint8Array(16)))
}

/**
 * The key that wraps a vault or note key. [spec] is a kdf.ts spec (Argon2id with its parameters and
 * salt) or, for keys wrapped before Argon2id, a bare PBKDF2 salt used with [legacyIterations].
 */
export async function deriveWrappingKey(pin: string, spec: string, legacyIterations = ITERATIONS): Promise<CryptoKey> {
  return importKey(await kdf.derive(pin, spec, legacyIterations), false)
}

/** A new Argon2id spec (with a fresh salt) to wrap a key under. */
export function newKdfSpec(): string {
  return kdf.newSpec()
}

async function encrypt(plain: Uint8Array, key: CryptoKey): Promise<Uint8Array> {
  const iv = crypto.getRandomValues(new Uint8Array(new ArrayBuffer(IV_BYTES)))
  const ct = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, tagLength: 128 }, key, buf(plain)))
  const out = new Uint8Array(IV_BYTES + ct.length)
  out.set(iv)
  out.set(ct, IV_BYTES)
  return out
}

async function decrypt(encoded: string, key: CryptoKey): Promise<Uint8Array | null> {
  try {
    const data = b64decode(encoded)
    if (data.length <= IV_BYTES) return null
    const pt = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: buf(data.subarray(0, IV_BYTES)), tagLength: 128 },
      key,
      buf(data.subarray(IV_BYTES)),
    )
    return new Uint8Array(pt)
  } catch {
    return null
  }
}

export async function seal(plain: string, key: CryptoKey): Promise<string> {
  if (plain === '' || isSealed(plain)) return plain
  return PREFIX + b64encode(await encrypt(new TextEncoder().encode(plain), key))
}

/** Plain text of [value], [value] itself if it isn't sealed, or null when [key] can't open it. */
export async function open(value: string, key: CryptoKey | null | undefined): Promise<string | null> {
  if (!isSealed(value)) return value
  if (!key) return null
  const bytes = await decrypt(value.slice(PREFIX.length), key)
  return bytes ? new TextDecoder().decode(bytes) : null
}

export async function wrapKey(vaultKey: CryptoKey, wrappingKey: CryptoKey): Promise<string> {
  const raw = new Uint8Array(await crypto.subtle.exportKey('raw', vaultKey))
  return PREFIX + b64encode(await encrypt(raw, wrappingKey))
}

export async function unwrapKey(wrapped: string, wrappingKey: CryptoKey): Promise<CryptoKey | null> {
  if (!isSealed(wrapped)) return null
  const bytes = await decrypt(wrapped.slice(PREFIX.length), wrappingKey)
  return bytes && bytes.length === KEY_BYTES ? importKey(bytes) : null
}

export interface VaultKeyMaterial {
  /** The KDF spec (kdf.ts); named keySalt because it held only a PBKDF2 salt before Argon2id. */
  keySalt: string
  wrappedKey: string
}

/** Opens the vault key with the PIN; null when the PIN is wrong. */
export async function openVault(material: VaultKeyMaterial, pin: string): Promise<CryptoKey | null> {
  try {
    return await unwrapKey(material.wrappedKey, await deriveWrappingKey(pin, material.keySalt))
  } catch {
    return null
  }
}

/** True when the vault key was wrapped with an older KDF and should be re-wrapped once opened. */
export function vaultNeedsRewrap(material: VaultKeyMaterial): boolean {
  return !kdf.isCurrent(material.keySalt)
}

/** [key] wrapped under [pin] with the current KDF. */
export async function wrapVault(key: CryptoKey, pin: string): Promise<VaultKeyMaterial> {
  const keySalt = newKdfSpec()
  return { keySalt, wrappedKey: await wrapKey(key, await deriveWrappingKey(pin, keySalt)) }
}

export async function createVault(pin: string): Promise<{ material: VaultKeyMaterial; key: CryptoKey }> {
  const key = await newVaultKey()
  return { material: await wrapVault(key, pin), key }
}

export const MIN_SENSITIVE_PASSWORD = 4

/** [key] wrapped under [password], stored on the note as `<kdf spec>|<wrapped key>`. */
export async function wrapSensitive(key: CryptoKey, password: string): Promise<string> {
  const spec = newKdfSpec()
  return `${spec}|${await wrapKey(key, await deriveWrappingKey(password, spec))}`
}

/** A new key for a sensitive note, stored as `<kdf spec>|<wrapped key>`. */
export async function protectNote(password: string): Promise<{ stored: string; key: CryptoKey }> {
  if (password.length < MIN_SENSITIVE_PASSWORD) throw new Error('Password too short')
  const key = await newVaultKey()
  return { stored: await wrapSensitive(key, password), key }
}

export async function openSensitive(stored: string, password: string): Promise<CryptoKey | null> {
  const i = stored.indexOf('|')
  if (i <= 0 || i === stored.length - 1) return null
  try {
    return await unwrapKey(stored.slice(i + 1), await deriveWrappingKey(password, stored.slice(0, i)))
  } catch {
    return null
  }
}

/** True when a sensitive note's key was wrapped with an older KDF and should be re-wrapped once opened. */
export function sensitiveNeedsRewrap(stored: string): boolean {
  const i = stored.indexOf('|')
  return !kdf.isCurrent(i > 0 ? stored.slice(0, i) : '')
}

export async function sha256Hex(input: string): Promise<string> {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(input)))
  return Array.from(d, (b) => b.toString(16).padStart(2, '0')).join('')
}
