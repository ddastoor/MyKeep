// Optional masking of personal details before text is sent to an AI provider. Each detail found
// is swapped for a stand-in such as "[phone 1]"; the same value always gets the same stand-in, and
// the real values are put back into the answer on this device, so the provider never sees them.
// Same rules on Android (AiRedact.kt); keep the two in step.

export type MaskKind = 'email' | 'phone' | 'card' | 'account' | 'secret' | 'address' | 'name'

export interface Masked { kind: MaskKind; value: string; token: string }
export interface Redaction { text: string; items: Masked[] }

const SECRET_WORDS = 'password|passcode|passwd|pwd|pin|otp|one[- ]time code|verification code|security code|cvv|cvc'
const STREET_WORDS = 'street|st|road|rd|avenue|ave|lane|ln|drive|dr|boulevard|blvd|crescent|terrace|marg|nagar|colony|sector|apartments?|society|layout'

function luhn(digits: string): boolean {
  let sum = 0
  for (let i = 0; i < digits.length; i++) {
    let d = Number(digits[digits.length - 1 - i])
    if (i % 2 === 1) { d *= 2; if (d > 9) d -= 9 }
    sum += d
  }
  return sum % 10 === 0
}

/** The rules, in the order they run: earlier ones win where two would match the same text. */
interface Rule { kind: MaskKind; re: RegExp; groups?: number[]; test?: (m: string) => boolean }

function rules(names: string[]): Rule[] {
  const list: Rule[] = [
    // "Password: hunter2", "PIN = 1234", "OTP 482913": the value after the word (with a ":" or
    // "is" before it, or containing a digit, so "pin it to the wall" is left alone).
    { kind: 'secret', re: new RegExp(`\\b(?:${SECRET_WORDS})\\b\\s*(?:(?:is|[:=\\-–])\\s*([^\\s,;]{3,})|(\\S*\\d\\S*))`, 'gi'), groups: [1, 2] },
    { kind: 'email', re: /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g },
    { kind: 'card', re: /\b(?:\d[ -]?){12,18}\d\b/g, test: (m) => luhn(m.replace(/\D/g, '')) },
    { kind: 'account', re: /\b[A-Z]{2}\d{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,3})?\b/g }, // IBAN
    { kind: 'account', re: /\b\d{3}-\d{2}-\d{4}\b/g }, // US SSN
    { kind: 'account', re: /\b[A-Z]{5}\d{4}[A-Z]\b/g }, // Indian PAN
    { kind: 'phone', re: /(?:\+\d{1,3}[\s.-]?)?(?:\(\d{2,4}\)[\s.-]?)?\d{2,5}(?:[\s.-]\d{2,5}){1,4}\b|\+\d{1,3}[\s.-]?\d{6,12}\b|\+\d{8,14}\b|\b\d{10}\b/g,
      // 10 to 15 digits, or 8+ after a "+": years, dates and prices stay.
      test: (m) => { const n = m.replace(/\D/g, '').length; return (n >= 10 || (m.trim().startsWith('+') && n >= 8)) && n <= 15 && !/^\d{4}[-./]\d{2}[-./]\d{2}$|^\d{2}[-./]\d{2}[-./]\d{4}$/.test(m.trim()) } },
    { kind: 'account', re: /\b\d{9,18}\b/g },
    // "12 Baker Street", "Flat 4B, Sunrise Apartments", "221B Baker St": a house number and a street word.
    { kind: 'address', re: new RegExp(`\\b\\d{1,5}[A-Za-z]?(?:[ ,]+[A-Z][\\w'-]*){0,3}[ ,]+(?:${STREET_WORDS.split('|').map((w) => `[${w[0].toUpperCase()}${w[0]}]${w.slice(1)}`).join('|')})\\b\\.?`, 'g') },
    { kind: 'address', re: /\b(?:flat|apt|apartment|house|plot|door)\s*(?:no\.?\s*)?\d[\w/-]*(?:,?\s+[A-Z][\w'-]*){0,4}/gi },
  ]
  for (const n of names) {
    const escaped = n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    list.push({ kind: 'name', re: new RegExp(`(?<![A-Za-z0-9_])${escaped}(?![A-Za-z0-9_])`, 'g') })
  }
  return list
}

/**
 * Masks the personal details in each text with one shared set of stand-ins. [names] are extra
 * values to mask as names (the people a note mentions), used when the user asks to mask names too.
 */
export function redact(texts: string[], names: string[] = []): { texts: string[]; items: Masked[] } {
  const items: Masked[] = []
  const counts: Partial<Record<MaskKind, number>> = {}
  const tokenFor = (kind: MaskKind, value: string) => {
    const hit = items.find((i) => i.kind === kind && i.value === value)
    if (hit) return hit.token
    const n = (counts[kind] = (counts[kind] ?? 0) + 1)
    const token = `[${kind} ${n}]`
    items.push({ kind, value, token })
    return token
  }
  const rs = rules([...new Set(names.map((n) => n.trim()).filter((n) => n.length > 2))].sort((a, b) => b.length - a.length))
  const out = texts.map((t) => {
    let s = t
    for (const r of rs) {
      s = s.replace(r.re, (...args) => {
        const whole = args[0] as string
        // Never mask inside a stand-in that's already there.
        if (/^\[\w+ \d+\]$/.test(whole) || /\[(?:email|phone|card|account|secret|address|name) \d+\]/.test(whole)) return whole
        const part = r.groups ? r.groups.map((g) => args[g] as string | undefined).find((x) => x) : whole
        if (!part || (r.test && !r.test(part))) return whole
        const value = part.trim()
        return whole.replace(value, tokenFor(r.kind, value))
      })
    }
    return s
  })
  return { texts: out, items }
}

/** Puts the real values back in place of their stand-ins. */
export function unmask(text: string, items: Masked[]): string {
  if (!items.length || !text) return text
  return text.replace(/\[(email|phone|card|account|secret|address|name) (\d+)\]/g, (t) => items.find((i) => i.token === t)?.value ?? t)
}

export const MASK_LABELS: Record<MaskKind, string> = {
  email: 'email', phone: 'phone number', card: 'card number', account: 'account or ID number', secret: 'password or code', address: 'address', name: 'name',
}
