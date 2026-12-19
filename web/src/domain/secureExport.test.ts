import { describe, expect, it } from 'vitest'
import { decryptExport, encryptExport, isSecureExport } from './secureExport'

describe('password-protected export', () => {
  it('round-trips and rejects a wrong password', async () => {
    const f = await encryptExport('{"notes":[1,2]}', 'correct horse', 'bundle', { memoryKiB: 64, iterations: 1, parallelism: 1 })
    const text = JSON.stringify(f)
    expect(isSecureExport(text)).toBe(true)
    expect(text).not.toContain('notes')
    expect(await decryptExport(text, 'correct horse')).toBe('{"notes":[1,2]}')
    expect(await decryptExport(text, 'wrong password')).toBeNull()
    expect(isSecureExport('{"notes":[]}')).toBe(false)
  })
  it('refuses short passwords', async () => {
    await expect(encryptExport('x', '123')).rejects.toThrow()
  })
})
