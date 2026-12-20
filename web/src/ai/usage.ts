// The AI usage meter: requests sent to the AI provider today, against a daily limit the person
// sets (for example their free tier's), with an optional hard cap that stops further requests for
// the day. Counted per device, like Android (com.example.ai.AiUsage). Every request sent counts,
// retries included, because providers count those against the quota too.

export interface AiUsageSettings {
  /** Requests per day to compare against; 0 = no limit set. */
  dailyLimit: number
  /** Stop sending requests once today's count reaches the limit. */
  capAtLimit: boolean
}

export interface AiUsageDay { day: string; count: number }

const USAGE_KEY = 'mykeep.aiUsage'
const SETTINGS_KEY = 'mykeep.aiUsageSettings'
export const DEFAULT_USAGE_SETTINGS: AiUsageSettings = { dailyLimit: 0, capAtLimit: false }

/** Today's date in local time, "2026-12-20": the count starts again at local midnight. */
export function dayKey(now = new Date()): string {
  const p = (x: number) => String(x).padStart(2, '0')
  return `${now.getFullYear()}-${p(now.getMonth() + 1)}-${p(now.getDate())}`
}

/** [u] as of [day]: a count from an earlier day is back to 0. */
export function rollOver(u: AiUsageDay | null, day: string): AiUsageDay {
  return u && u.day === day ? u : { day, count: 0 }
}

/** True when the cap is on and today's count has reached it. */
export function isCapped(u: AiUsageDay, s: AiUsageSettings): boolean {
  return s.capAtLimit && s.dailyLimit > 0 && u.count >= s.dailyLimit
}

/** "12 of 20 requests today" or "12 requests today". */
export function usageLabel(u: AiUsageDay, s: AiUsageSettings): string {
  const word = (n: number) => (n === 1 ? 'request' : 'requests')
  return s.dailyLimit > 0 ? `${u.count} of ${s.dailyLimit} ${word(s.dailyLimit)} today` : `${u.count} ${word(u.count)} today`
}

export const CAP_MESSAGE = (s: AiUsageSettings) =>
  `You've reached your daily AI cap of ${s.dailyLimit} requests. It resets at midnight, or you can raise or turn off the cap in AI settings.`

function read<T>(key: string): T | null {
  try { const v = localStorage.getItem(key); return v ? (JSON.parse(v) as T) : null } catch { return null }
}

export function getUsageSettings(): AiUsageSettings {
  const s = read<Partial<AiUsageSettings>>(SETTINGS_KEY) ?? {}
  return { dailyLimit: Math.max(0, Math.floor(Number(s.dailyLimit) || 0)), capAtLimit: !!s.capAtLimit }
}

export function setUsageSettings(s: AiUsageSettings) {
  localStorage.setItem(SETTINGS_KEY, JSON.stringify({ dailyLimit: Math.max(0, Math.floor(s.dailyLimit || 0)), capAtLimit: s.capAtLimit }))
  notify()
}

export function getUsage(now = new Date()): AiUsageDay {
  return rollOver(read<AiUsageDay>(USAGE_KEY), dayKey(now))
}

/** Counts one request sent now. */
export function recordRequest(now = new Date()) {
  const u = getUsage(now)
  localStorage.setItem(USAGE_KEY, JSON.stringify({ day: u.day, count: u.count + 1 }))
  notify()
}

/** The cap message when no more requests may be sent today, else null. */
export function capReached(now = new Date()): string | null {
  const s = getUsageSettings()
  return isCapped(getUsage(now), s) ? CAP_MESSAGE(s) : null
}

const listeners = new Set<() => void>()
function notify() { listeners.forEach((l) => l()) }
/** Calls [l] whenever the count or settings change; returns the unsubscribe function. */
export function onUsageChange(l: () => void): () => void {
  listeners.add(l)
  return () => { listeners.delete(l) }
}
