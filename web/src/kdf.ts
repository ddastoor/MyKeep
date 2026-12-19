// Password and PIN key derivation, byte for byte the same as the Android app (Kdf.kt).
//
// Every key derived from a password carries a "KDF spec" saying how it was made, kept where the
// salt used to be (the vault's keySalt, a sensitive note's `<spec>|<wrapped key>`):
//   - `argon2id$v=19$m=<KiB>,t=<passes>,p=<lanes>$<Base64 salt>`: Argon2id (v1.3), 32-byte output.
//   - a bare Base64 salt (no `$`, which Base64 never contains): the original PBKDF2-HMAC-SHA256 with
//     LEGACY_PBKDF2_ITERATIONS. Still read, and replaced on the next successful unlock.
// Passwords are always UTF-8. Shared test vectors: testdata/kdf-vectors.json.

export const ARGON2ID = 'argon2id'
export const LEGACY_PBKDF2_ITERATIONS = 120_000
export const KEY_BYTES = 32
const SALT_BYTES = 16
const VERSION = 19

export interface KdfParams { memoryKiB: number; iterations: number; parallelism: number }

/** OWASP's first recommended Argon2id setting: 19 MiB, 2 passes, 1 lane. */
export const DEFAULT_PARAMS: KdfParams = { memoryKiB: 19_456, iterations: 2, parallelism: 1 }
const MAX: KdfParams = { memoryKiB: 1_048_576, iterations: 64, parallelism: 16 }

export type Spec =
  | { kind: 'argon2id'; params: KdfParams; salt: Uint8Array }
  | { kind: 'pbkdf2'; salt: Uint8Array; iterations: number }

function b64(bytes: Uint8Array): string {
  let s = ''
  for (const b of bytes) s += String.fromCharCode(b)
  return btoa(s)
}
function unb64(text: string): Uint8Array {
  return Uint8Array.from(atob(text), (c) => c.charCodeAt(0))
}

export function isAtLeast(p: KdfParams, other: KdfParams): boolean {
  return p.memoryKiB >= other.memoryKiB && p.iterations >= other.iterations && p.parallelism >= other.parallelism
}

export function validParams(p: KdfParams): boolean {
  const int = (n: unknown) => typeof n === 'number' && Number.isInteger(n)
  return int(p.memoryKiB) && int(p.iterations) && int(p.parallelism) &&
    p.parallelism >= 1 && p.parallelism <= MAX.parallelism && p.iterations >= 1 && p.iterations <= MAX.iterations &&
    p.memoryKiB >= 8 * p.parallelism && p.memoryKiB <= MAX.memoryKiB
}

export function formatSpec(params: KdfParams, salt: Uint8Array): string {
  return `${ARGON2ID}$v=${VERSION}$m=${params.memoryKiB},t=${params.iterations},p=${params.parallelism}$${b64(salt)}`
}

/** A fresh spec with a new random salt and the current parameters. */
export function newSpec(params: KdfParams = DEFAULT_PARAMS): string {
  return formatSpec(params, crypto.getRandomValues(new Uint8Array(SALT_BYTES)))
}

/** `m=…,t=…,p=…`, or null when malformed or out of range. */
export function parseParams(text: string): KdfParams | null {
  const map = new Map<string, number>()
  for (const kv of text.split(',')) {
    const [k, v = ''] = kv.split('=')
    map.set(k, /^\d{1,9}$/.test(v) ? Number(v) : NaN)
  }
  const p = { memoryKiB: map.get('m') ?? NaN, iterations: map.get('t') ?? NaN, parallelism: map.get('p') ?? NaN }
  return validParams(p) ? p : null
}

/** The spec in [text], or null when it can't be read. A bare salt is the legacy PBKDF2 one. */
export function parseSpec(text: string, legacyIterations = LEGACY_PBKDF2_ITERATIONS): Spec | null {
  try {
    if (!text.includes('$')) return { kind: 'pbkdf2', salt: unb64(text), iterations: legacyIterations }
    const parts = text.split('$')
    if (parts.length !== 4 || parts[0] !== ARGON2ID || parts[1] !== `v=${VERSION}`) return null
    const params = parseParams(parts[2])
    return params ? { kind: 'argon2id', params, salt: unb64(parts[3]) } : null
  } catch {
    return null
  }
}

/** True when [spec] is Argon2id at least as strong as DEFAULT_PARAMS; anything else is re-wrapped on unlock. */
export function isCurrent(spec: string): boolean {
  const s = parseSpec(spec)
  return s?.kind === 'argon2id' && isAtLeast(s.params, DEFAULT_PARAMS)
}

export async function argon2id(password: string | Uint8Array, salt: Uint8Array, params: KdfParams, length = KEY_BYTES): Promise<Uint8Array> {
  if (!validParams(params)) throw new Error('Bad Argon2 parameters')
  // Loaded on first use so the WebAssembly stays out of the start-up bundle.
  const { argon2id: hash } = await import('hash-wasm')
  return hash({
    password: typeof password === 'string' ? new TextEncoder().encode(password) : password, salt,
    memorySize: params.memoryKiB, iterations: params.iterations, parallelism: params.parallelism,
    hashLength: length, outputType: 'binary',
  })
}

export async function pbkdf2(password: string, salt: Uint8Array, iterations: number, length = KEY_BYTES): Promise<Uint8Array> {
  // Java's PBEKeySpec encodes the char[] password as UTF-8 for PBKDF2WithHmacSHA256.
  const base = await crypto.subtle.importKey('raw', new TextEncoder().encode(password), 'PBKDF2', false, ['deriveBits'])
  const bits = await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: salt as BufferSource, iterations }, base, length * 8)
  return new Uint8Array(bits)
}

/** The 32-byte key [password] gives under [spec]. Throws on an unreadable spec. */
export async function derive(password: string, spec: string, legacyIterations = LEGACY_PBKDF2_ITERATIONS): Promise<Uint8Array> {
  const s = parseSpec(spec, legacyIterations)
  if (!s) throw new Error('Unknown key format')
  return s.kind === 'argon2id' ? argon2id(password, s.salt, s.params) : pbkdf2(password, s.salt, s.iterations)
}
