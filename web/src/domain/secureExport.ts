// Password-protected exports, readable by both apps (port: SecureExport.kt). The file is JSON:
//   { "mykeepEncrypted": 1, "kdf": "PBKDF2WithHmacSHA256", "iterations": 120000, "salt": <base64>, "data": "mkv1:<base64 iv+ciphertext>" }
// where data is the Drive sync bundle (or a Markdown/JSON export) sealed with AES-256-GCM under a key
// derived from the password, the same scheme as the vault (vault.ts / VaultCrypto.kt).
import * as vault from '../vault'

export const SECURE_EXPORT_VERSION = 1
export const MIN_EXPORT_PASSWORD = 6

export interface SecureExportFile {
  mykeepEncrypted: number
  kdf: string
  iterations: number
  salt: string
  /** What is inside: "bundle" (a MyKeep backup) or "notes" (exported notes as JSON). */
  content: string
  data: string
}

export async function encryptExport(plain: string, password: string, content = 'bundle', iterations = vault.ITERATIONS): Promise<SecureExportFile> {
  if (password.length < MIN_EXPORT_PASSWORD) throw new Error(`Use at least ${MIN_EXPORT_PASSWORD} characters`)
  const salt = vault.newSalt()
  const key = await vault.deriveWrappingKey(password, salt, iterations)
  // seal() leaves "" as is; an empty export still gets encrypted as "{}".
  return { mykeepEncrypted: SECURE_EXPORT_VERSION, kdf: 'PBKDF2WithHmacSHA256', iterations, salt, content, data: await vault.seal(plain || '{}', key) }
}

export function isSecureExport(text: string): boolean {
  try { const j = JSON.parse(text); return typeof j?.mykeepEncrypted === 'number' && typeof j?.data === 'string' } catch { return false }
}

/** The plain text, or null when the password is wrong or the file is damaged. */
export async function decryptExport(text: string, password: string): Promise<string | null> {
  let f: SecureExportFile
  try { f = JSON.parse(text) } catch { return null }
  if (typeof f?.data !== 'string' || typeof f.salt !== 'string') return null
  const key = await vault.deriveWrappingKey(password, f.salt, f.iterations || vault.ITERATIONS)
  return vault.open(f.data, key)
}
