// Thinking effort: how hard the model thinks before answering. Each provider (and each model)
// takes different values, so the choices are worked out per model: from the provider's models
// API where it says (Claude lists its effort levels, Gemini says whether a model thinks at all),
// and from the providers' documented tables otherwise. Same logic on Android (AiEffort.kt).
import { httpFetch, type ProviderId } from './providers'

export interface EffortOption { value: string; label: string }
export interface EffortInfo {
  /** 'level' = a named level (Gemini 3 thinkingLevel, OpenAI reasoning_effort, Claude effort); 'budget' = Gemini 2.5 thinkingBudget tokens. */
  kind: 'level' | 'budget'
  options: EffortOption[]
  /** What MyKeep uses until you pick something: the quickest sensible setting. */
  default: string
}

const LEVEL_LABELS: Record<string, string> = {
  none: 'None (no thinking)', minimal: 'Minimal (fastest)', low: 'Low (fast)', medium: 'Medium',
  high: 'High (thorough)', xhigh: 'Extra high (slow)', max: 'Max (slowest)',
}
const levels = (values: string[], def: string): EffortInfo => ({
  kind: 'level', options: values.map((v) => ({ value: v, label: LEVEL_LABELS[v] ?? v })), default: values.includes(def) ? def : values[0],
})
function budgets(off: boolean, high: number, def: string): EffortInfo {
  const options: EffortOption[] = [
    ...(off ? [{ value: '0', label: 'Off (fastest)' }] : []),
    { value: '1024', label: 'Low (about 1K tokens)' },
    { value: '8192', label: 'Medium (about 8K tokens)' },
    { value: String(high), label: `High (about ${Math.round(high / 1024)}K tokens)` },
    { value: '-1', label: 'Dynamic (model decides)' },
  ]
  return { kind: 'budget', options, default: def }
}

export const ANTHROPIC_LEVELS = ['low', 'medium', 'high', 'xhigh', 'max']

/** The choices for a model from the providers' documented tables, without asking the provider. */
export function staticEffort(provider: ProviderId, model: string): EffortInfo | null {
  const m = model.toLowerCase().replace(/^models\//, '')
  if (provider === 'gemini') {
    if (/gemma|gemini-(1\.|2\.0)|embedding|-tts|image|live/.test(m)) return null
    if (/gemini-2\.5-pro/.test(m)) return budgets(false, 32768, '1024')
    if (/gemini-2\.5-flash-lite/.test(m)) return budgets(true, 24576, '0')
    if (/gemini-2\.5-flash/.test(m)) return budgets(true, 24576, '1024')
    if (/flash-lite/.test(m)) return levels(['minimal', 'low', 'medium', 'high'], 'minimal')
    if (/gemini-3\.8|gemini-4|gemini-flash-latest/.test(m)) return levels(['low', 'medium', 'high'], 'low')
    if (/gemini-3(\.\d+)?-flash/.test(m)) return levels(['minimal', 'low', 'medium', 'high'], 'low')
    if (/pro/.test(m)) return levels(['low', 'high'], 'low')
    return levels(['low', 'medium', 'high'], 'low')
  }
  if (provider === 'openai') {
    if (/^gpt-6\.3-astra/.test(m)) return levels(['low', 'medium', 'high', 'xhigh', 'max'], 'low')
    if (/^gpt-6/.test(m)) return levels(['low', 'medium', 'high', 'xhigh'], 'low')
    if (/^gpt-5/.test(m)) return levels(['minimal', 'low', 'medium', 'high'], 'low')
    if (/^o\d/.test(m)) return levels(['low', 'medium', 'high'], 'low')
    return null
  }
  if (/^claude-(opus|sonnet|haiku|fable|mythos)-5/.test(m) || /^claude-opus-4-[78]/.test(m)) return levels(ANTHROPIC_LEVELS, 'low')
  if (/^claude-(opus|sonnet)-4-6/.test(m)) return levels(['low', 'medium', 'high', 'max'], 'low')
  if (/^claude-opus-4-5/.test(m)) return levels(['low', 'medium', 'high'], 'low')
  return null
}

/**
 * Asks the provider about the model and returns its choices: Claude's models API lists the effort
 * levels each model supports; Gemini's says whether the model thinks at all. Falls back to the
 * documented table when the provider can't be reached or doesn't say.
 */
export async function fetchEffort(provider: ProviderId, apiKey: string, model: string): Promise<EffortInfo | null> {
  const fallback = staticEffort(provider, model)
  try {
    if (provider === 'anthropic') {
      const res = await httpFetch(`https://api.anthropic.com/v1/models/${encodeURIComponent(model)}`, {
        headers: { 'x-api-key': apiKey, 'anthropic-version': '2023-06-01', 'anthropic-dangerous-direct-browser-access': 'true' },
      })
      if (!res.ok) return fallback
      const effort = (await res.json())?.capabilities?.effort
      if (!effort) return fallback
      if (effort.supported === false) return null
      const supported = ANTHROPIC_LEVELS.filter((l) => effort[l]?.supported)
      return supported.length ? levels(supported, 'low') : fallback
    }
    if (provider === 'gemini') {
      const res = await httpFetch(`https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}`, { headers: { 'x-goog-api-key': apiKey } })
      if (!res.ok) return fallback
      const j = await res.json()
      if (j?.thinking === false) return null
      return fallback ?? (j?.thinking ? levels(['low', 'medium', 'high'], 'low') : null)
    }
  } catch { /* offline: use the table */ }
  return fallback
}

/** The effort to send: the saved choice if the model offers it, otherwise the model's default. */
export function effectiveEffort(info: EffortInfo | null, saved: string | undefined): string | undefined {
  if (!info) return undefined
  return saved && info.options.some((o) => o.value === saved) ? saved : info.default
}
