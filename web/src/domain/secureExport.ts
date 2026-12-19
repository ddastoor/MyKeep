// Password-protected exports, readable by both apps (port: SecureExport.kt). The file is JSON:
//   { "mykeepEncrypted": 1, "kdf": "argon2id", "memoryKiB": 19456, "iterations": 2, "parallelism": 1,
//     "salt": <base64>, "content": "bundle", "data": "mkv1:<base64 iv+ciphertext>" }
// where data is the Drive sync bundle (or a Markdown/JSON export) sealed with AES-256-GCM under a key
// derived from the password, the same scheme as the vault (vault.ts / kdf.ts). Older files say
// "kdf": "PBKDF2WithHmacSHA256" with an iteration count, and still open.
import * as vault from '../vault'
import * as kdf from '../kdf'

export const SECURE_EXPORT_VERSION = 1
export const MIN_EXPORT_PASSWORD = 6
export const LEGACY_KDF = 'PBKDF2WithHmacSHA256'

export interface SecureExportFile {
  mykeepEncrypted: number
  /** "argon2id", or "PBKDF2WithHmacSHA256" in files made before Argon2id. */
  kdf: string
  /** Argon2id passes, or PBKDF2 iterations in older files. */
  iterations: number
  memoryKiB?: number
  parallelism?: number
  salt: string
  /** What is inside: "bundle" (a MyKeep backup) or "notes" (exported notes as JSON). */
  content: string
  data: string
}

export async function encryptExport(plain: string, password: string, content = 'bundle', params: kdf.KdfParams = kdf.DEFAULT_PARAMS): Promise<SecureExportFile> {
  if (password.length < MIN_EXPORT_PASSWORD) throw new Error(`Use at least ${MIN_EXPORT_PASSWORD} characters`)
  const spec = kdf.newSpec(params)
  const key = await vault.deriveWrappingKey(password, spec)
  // seal() leaves "" as is; an empty export still gets encrypted as "{}".
  return {
    mykeepEncrypted: SECURE_EXPORT_VERSION, kdf: kdf.ARGON2ID,
    memoryKiB: params.memoryKiB, iterations: params.iterations, parallelism: params.parallelism,
    salt: spec.slice(spec.lastIndexOf('$') + 1), content, data: await vault.seal(plain || '{}', key),
  }
}

export function isSecureExport(text: string): boolean {
  try { const j = JSON.parse(text); return typeof j?.mykeepEncrypted === 'number' && typeof j?.data === 'string' } catch { return false }
}

/** The plain text, or null when the password is wrong or the file is damaged. */
export async function decryptExport(text: string, password: string): Promise<string | null> {
  let f: SecureExportFile
  try { f = JSON.parse(text) } catch { return null }
  if (typeof f?.data !== 'string' || typeof f.salt !== 'string' || f.salt.includes('$')) return null
  try {
    let key: CryptoKey
    if (f.kdf === kdf.ARGON2ID) {
      const params = { memoryKiB: f.memoryKiB ?? NaN, iterations: f.iterations, parallelism: f.parallelism ?? NaN }
      if (!kdf.validParams(params)) return null
      key = await vault.deriveWrappingKey(password, kdf.formatSpec(params, vault.b64decode(f.salt)))
    } else if (f.kdf === undefined || f.kdf === LEGACY_KDF) {
      key = await vault.deriveWrappingKey(password, f.salt, f.iterations > 0 ? f.iterations : vault.ITERATIONS)
    } else {
      return null
    }
    return await vault.open(f.data, key)
  } catch {
    return null
  }
}
