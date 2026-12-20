// Sensitive data alert (AI idea 46): spots passwords, PINs, card numbers and secret keys in an
// unlocked note, on the device, so the editor can offer to lock it. Nothing is sent anywhere.
// Same rules on Android (domain/SensitiveData.kt).

export type SensitiveKind = 'password' | 'card' | 'key'

const LABELLED = /\b(password|passwd|pwd|passcode|pin|cvv|cvc|otp|wifi key|passphrase|seed phrase|recovery phrase)\b\s*[:=\-–]\s*\S{3,}/i
const SECRET_KEY = /\b(sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{30,}|gh[pousr]_[A-Za-z0-9]{30,}|xox[abp]-[A-Za-z0-9-]{20,})\b|-----BEGIN [A-Z ]*PRIVATE KEY-----/
const CARD_CANDIDATE = /\b(?:\d[ -]?){12,18}\d\b/g

/** True for a 13 to 19 digit number that passes the Luhn check, like a payment card. */
export function looksLikeCard(s: string): boolean {
  const d = s.replace(/[ -]/g, '')
  if (d.length < 13 || d.length > 19 || /^(\d)\1+$/.test(d)) return false
  let sum = 0
  for (let i = 0; i < d.length; i++) {
    let n = Number(d[d.length - 1 - i])
    if (i % 2 === 1) { n *= 2; if (n > 9) n -= 9 }
    sum += n
  }
  return sum % 10 === 0
}

/** What kinds of sensitive data the text seems to hold, in a fixed order. */
export function detectSensitive(text: string): SensitiveKind[] {
  const out: SensitiveKind[] = []
  if (LABELLED.test(text)) out.push('password')
  if ((text.match(CARD_CANDIDATE) ?? []).some(looksLikeCard)) out.push('card')
  if (SECRET_KEY.test(text)) out.push('key')
  return out
}

/** "a password and a card number" for the alert. */
export function sensitiveLabel(kinds: SensitiveKind[]): string {
  const words = kinds.map((k) => (k === 'password' ? 'a password or PIN' : k === 'card' ? 'a card number' : 'a secret key'))
  return words.length <= 1 ? words.join('') : `${words.slice(0, -1).join(', ')} and ${words[words.length - 1]}`
}

const DISMISSED = 'mykeep.sensitiveAlertDismissed'
export function alertDismissed(noteId: string): boolean {
  try { return (JSON.parse(localStorage.getItem(DISMISSED) ?? '[]') as string[]).includes(noteId) } catch { return false }
}
export function dismissAlert(noteId: string) {
  try {
    const list = (JSON.parse(localStorage.getItem(DISMISSED) ?? '[]') as string[]).filter((x) => x !== noteId)
    localStorage.setItem(DISMISSED, JSON.stringify([...list, noteId].slice(-500)))
  } catch { /* storage full or blocked: the alert just shows again */ }
}
