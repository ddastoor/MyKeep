// Bring-your-own-key AI: one small client for each provider the user can pick (Gemini, OpenAI,
// Claude), all spoken to straight from the browser with the user's own key. The Android app has
// the same adapters in com.example.ai.AiProviders; keep the two in step.
//
// Conversations are kept in a provider-neutral shape (AiMessage). Each adapter turns that into its
// provider's request and reads the reply back into text plus tool calls. A model turn also keeps
// its raw reply, because Gemini (thought signatures) and Claude (thinking blocks) need it sent back
// unchanged on the next request.

import { staticEffort } from './effort'
import * as usage from './usage'

export type ProviderId = 'gemini' | 'openai' | 'anthropic'

export interface ProviderInfo {
  id: ProviderId
  name: string
  defaultModel: string
  models: string[]
  /** Where to create a key. */
  keyUrl: string
  keyHint: string
}

export const PROVIDERS: ProviderInfo[] = [
  {
    id: 'gemini', name: 'Google Gemini', defaultModel: 'gemini-flash-latest',
    models: ['gemini-flash-latest', 'gemini-flash-lite-latest', 'gemini-pro-latest', 'gemini-3.6-flash', 'gemini-3.5-flash-lite'],
    keyUrl: 'https://aistudio.google.com/apikey', keyHint: 'Starts with AIza',
  },
  {
    id: 'openai', name: 'OpenAI', defaultModel: 'gpt-5.4-mini',
    models: ['gpt-5.4-mini', 'gpt-6-luna', 'gpt-6.2-sol', 'gpt-6.3-astra'],
    keyUrl: 'https://platform.openai.com/api-keys', keyHint: 'Starts with sk-',
  },
  {
    id: 'anthropic', name: 'Anthropic Claude', defaultModel: 'claude-opus-5-5',
    models: ['claude-opus-5-5', 'claude-sonnet-5-5', 'claude-haiku-5-5'],
    keyUrl: 'https://console.anthropic.com/settings/keys', keyHint: 'Starts with sk-ant-',
  },
]

export function providerInfo(id: ProviderId): ProviderInfo {
  return PROVIDERS.find((p) => p.id === id) ?? PROVIDERS[0]
}

export interface ToolCall { id: string; name: string; args: Record<string, unknown> }
export interface ToolResult { id: string; name: string; result: unknown }
export interface AiImage { mimeType: string; base64: string }

export type AiMessage =
  | { role: 'user'; text: string; images?: AiImage[] }
  | { role: 'model'; text: string; toolCalls: ToolCall[]; raw?: unknown; provider?: ProviderId; /** The model that wrote it, when known. */ model?: string }
  | { role: 'tool'; results: ToolResult[] }

/** JSON Schema subset used for tool parameters: object, string, integer, boolean, array of strings. */
export interface JsonSchema {
  type: 'object' | 'string' | 'integer' | 'number' | 'boolean' | 'array'
  description?: string
  properties?: Record<string, JsonSchema>
  required?: string[]
  items?: JsonSchema
  enum?: string[]
}
export interface ToolSpec { name: string; description: string; parameters: JsonSchema }

export interface AiConfig {
  provider: ProviderId; model: string; apiKey: string
  /** Thinking effort picked in AI settings (see effort.ts); unset means the model's default there. */
  effort?: string
  /** A second key for the same service (say a free one), used when this key runs out of credits or quota. */
  backupKey?: string
}

export interface ModelReply {
  text: string; toolCalls: ToolCall[]; raw: unknown
  /** The model that answered: the chosen one, or a fallback when that one was busy. */
  model?: string
  /** True when the backup key answered because the main key had run out of credits or quota. */
  usedBackupKey?: boolean
}

export class AiError extends Error {
  constructor(message: string, readonly status = 0, readonly retryAfterMs = 0, readonly outOfCredits = false) { super(message) }
}

/**
 * True when an error means the key itself has run out (billing off, credits or prepaid balance
 * used up, quota exhausted), rather than the service being briefly busy.
 */
export function isOutOfCredits(status: number, body: string): boolean {
  if (status === 402) return true
  const words = /billing|credit|prepa(id|yment)|payment|insufficient_quota|quota|resource_exhausted|exhausted/i
  return (status === 429 || status === 403 || status === 400) && words.test(body)
}

/** fetch, swappable in tests. */
export let httpFetch: typeof fetch = (...a) => fetch(...a)
export function setFetchForTests(f: typeof fetch) { httpFetch = f }

const MAX_TOKENS = 16000

// ---------------- Gemini ----------------
function geminiSchema(s: JsonSchema): Record<string, unknown> {
  const out: Record<string, unknown> = { type: s.type.toUpperCase() }
  if (s.description) out.description = s.description
  if (s.enum) out.enum = s.enum
  if (s.items) out.items = geminiSchema(s.items)
  if (s.properties) out.properties = Object.fromEntries(Object.entries(s.properties).map(([k, v]) => [k, geminiSchema(v)]))
  if (s.required?.length) out.required = s.required
  return out
}

/** Gemini thinking: a thinkingLevel (Gemini 3 and later) or a thinkingBudget in tokens (Gemini 2.5). */
export interface GeminiThinking { kind: 'level' | 'budget'; value: string }

/**
 * Gemini thought signatures belong to the model that wrote them. When a turn moves to a fallback
 * model, another model's signatures are dropped; Gemini 3 and later still want one on each function
 * call, so those get the placeholder Google documents for history from elsewhere.
 */
const FOREIGN_SIGNATURE = 'skip_thought_signature_validator'
function foreignParts(parts: unknown[], target: string): unknown[] {
  const wantsSignature = staticEffort('gemini', target)?.kind === 'level'
  return parts.map((p) => {
    const { thoughtSignature: _, ...rest } = p as Record<string, unknown>
    return wantsSignature && rest.functionCall ? { ...rest, thoughtSignature: FOREIGN_SIGNATURE } : rest
  })
}

export function geminiRequest(system: string, messages: AiMessage[], tools: ToolSpec[], json: boolean, thinking?: GeminiThinking, targetModel?: string, allowTools = true) {
  const contents: unknown[] = []
  for (const m of messages) {
    if (m.role === 'user') {
      contents.push({ role: 'user', parts: [...(m.images ?? []).map((i) => ({ inlineData: { mimeType: i.mimeType, data: i.base64 } })), { text: m.text }] })
    } else if (m.role === 'model') {
      const raw = m.provider === 'gemini' ? m.raw as { parts?: unknown[] } | undefined : undefined
      if (raw?.parts?.length) contents.push({ role: 'model', parts: targetModel && m.model && m.model !== targetModel ? foreignParts(raw.parts, targetModel) : raw.parts })
      else contents.push({ role: 'model', parts: [...(m.text ? [{ text: m.text }] : []), ...m.toolCalls.map((c) => ({ functionCall: { name: c.name, args: c.args } }))] })
    } else {
      contents.push({ role: 'user', parts: m.results.map((r) => ({ functionResponse: { name: r.name, response: { result: r.result } } })) })
    }
  }
  const body: Record<string, unknown> = { systemInstruction: { parts: [{ text: system }] }, contents }
  if (tools.length) {
    body.tools = [{ functionDeclarations: tools.map((t) => ({ name: t.name, description: t.description, parameters: geminiSchema(t.parameters) })) }]
    if (!allowTools) body.toolConfig = { functionCallingConfig: { mode: 'NONE' } }
  }
  const gen: Record<string, unknown> = {}
  if (json) gen.responseMimeType = 'application/json'
  if (thinking) gen.thinkingConfig = thinking.kind === 'budget' ? { thinkingBudget: Number(thinking.value) } : { thinkingLevel: thinking.value }
  if (Object.keys(gen).length) body.generationConfig = gen
  return body
}

export function geminiReply(data: any): ModelReply {
  const cand = data?.candidates?.[0]
  if (!cand) {
    const block = data?.promptFeedback?.blockReason
    throw new AiError(block ? `Gemini declined this request (${String(block).toLowerCase()}).` : 'Gemini sent back an empty answer.')
  }
  const parts: any[] = cand.content?.parts ?? []
  const text = parts.filter((p) => typeof p.text === 'string' && !p.thought).map((p) => p.text).join('')
  const toolCalls = parts.filter((p) => p.functionCall).map((p, i) => ({
    id: p.functionCall.id ?? `call_${i}`, name: String(p.functionCall.name), args: (p.functionCall.args ?? {}) as Record<string, unknown>,
  }))
  if (!text && !toolCalls.length && cand.finishReason && cand.finishReason !== 'STOP') {
    throw new AiError(`Gemini stopped without an answer (${String(cand.finishReason).toLowerCase()}).`)
  }
  return { text, toolCalls, raw: { parts } }
}

// ---------------- OpenAI ----------------
export function openaiRequest(model: string, system: string, messages: AiMessage[], tools: ToolSpec[], json: boolean, effort?: string, allowTools = true) {
  const out: unknown[] = [{ role: 'system', content: system }]
  for (const m of messages) {
    if (m.role === 'user') {
      out.push(m.images?.length
        ? { role: 'user', content: [...m.images.map((i) => ({ type: 'image_url', image_url: { url: `data:${i.mimeType};base64,${i.base64}` } })), { type: 'text', text: m.text }] }
        : { role: 'user', content: m.text })
    } else if (m.role === 'model') {
      out.push({
        role: 'assistant', content: m.text || null,
        ...(m.toolCalls.length ? { tool_calls: m.toolCalls.map((c) => ({ id: c.id, type: 'function', function: { name: c.name, arguments: JSON.stringify(c.args) } })) } : {}),
      })
    } else {
      for (const r of m.results) out.push({ role: 'tool', tool_call_id: r.id, content: JSON.stringify(r.result) })
    }
  }
  const body: Record<string, unknown> = { model, messages: out }
  if (tools.length) {
    body.tools = tools.map((t) => ({ type: 'function', function: { name: t.name, description: t.description, parameters: t.parameters } }))
    if (!allowTools) body.tool_choice = 'none'
  }
  if (json) body.response_format = { type: 'json_object' }
  if (effort) body.reasoning_effort = effort
  return body
}

export function openaiReply(data: any): ModelReply {
  const msg = data?.choices?.[0]?.message
  if (!msg) throw new AiError('OpenAI sent back an empty answer.')
  if (msg.refusal) throw new AiError(String(msg.refusal))
  const toolCalls = (msg.tool_calls ?? []).map((c: any) => {
    let args: Record<string, unknown> = {}
    try { args = JSON.parse(c.function?.arguments || '{}') } catch { /* leave empty */ }
    return { id: String(c.id), name: String(c.function?.name), args }
  })
  return { text: typeof msg.content === 'string' ? msg.content : '', toolCalls, raw: msg }
}

// ---------------- Anthropic ----------------
export function anthropicRequest(model: string, system: string, messages: AiMessage[], tools: ToolSpec[], json: boolean, effort?: string, allowTools = true) {
  const out: { role: string; content: unknown }[] = []
  const push = (role: string, blocks: unknown[]) => {
    const last = out[out.length - 1]
    if (last && last.role === role && Array.isArray(last.content)) (last.content as unknown[]).push(...blocks)
    else out.push({ role, content: blocks })
  }
  for (const m of messages) {
    if (m.role === 'user') {
      push('user', [...(m.images ?? []).map((i) => ({ type: 'image', source: { type: 'base64', media_type: i.mimeType, data: i.base64 } })), { type: 'text', text: m.text }])
    } else if (m.role === 'model') {
      const raw = m.provider === 'anthropic' ? m.raw as unknown[] | undefined : undefined
      if (Array.isArray(raw) && raw.length) push('assistant', raw)
      else push('assistant', [...(m.text ? [{ type: 'text', text: m.text }] : []), ...m.toolCalls.map((c) => ({ type: 'tool_use', id: c.id, name: c.name, input: c.args }))])
    } else {
      push('user', m.results.map((r) => ({ type: 'tool_result', tool_use_id: r.id, content: JSON.stringify(r.result) })))
    }
  }
  const body: Record<string, unknown> = {
    model, max_tokens: MAX_TOKENS,
    system: json ? `${system}\n\nAnswer with one JSON object only, no other text.` : system,
    messages: out,
  }
  if (effort) body.output_config = { effort }
  if (tools.length) {
    body.tools = tools.map((t) => ({ name: t.name, description: t.description, input_schema: t.parameters }))
    if (!allowTools) body.tool_choice = { type: 'none' }
  }
  return body
}

export function anthropicReply(data: any): ModelReply {
  const content: any[] = data?.content ?? []
  if (data?.stop_reason === 'refusal') throw new AiError('Claude declined this request.')
  const text = content.filter((b) => b.type === 'text').map((b) => b.text).join('')
  const toolCalls = content.filter((b) => b.type === 'tool_use').map((b) => ({ id: String(b.id), name: String(b.name), args: (b.input ?? {}) as Record<string, unknown> }))
  if (!text && !toolCalls.length && data?.stop_reason === 'max_tokens') throw new AiError('The answer was too long and got cut off. Try a smaller request.')
  return { text, toolCalls, raw: content }
}

// ---------------- Calls ----------------
function endpoint(cfg: AiConfig, model: string): { url: string; headers: Record<string, string> } {
  switch (cfg.provider) {
    case 'gemini':
      return { url: `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`, headers: { 'x-goog-api-key': cfg.apiKey } }
    case 'openai':
      return { url: 'https://api.openai.com/v1/chat/completions', headers: { Authorization: `Bearer ${cfg.apiKey}` } }
    case 'anthropic':
      return {
        url: 'https://api.anthropic.com/v1/messages',
        headers: { 'x-api-key': cfg.apiKey, 'anthropic-version': '2023-06-01', 'anthropic-dangerous-direct-browser-access': 'true' },
      }
  }
}

/** Turns an error response into a sentence a person can act on. */
export function explainError(provider: ProviderId, status: number, body: string): string {
  let detail = ''
  try {
    const j = JSON.parse(body)
    detail = String(j?.error?.message ?? j?.message ?? '')
  } catch { detail = body.slice(0, 200) }
  const name = providerInfo(provider).name
  if (status === 400 && /api key not valid|invalid api key|API_KEY_INVALID/i.test(detail)) return `${name} says this key isn't valid. Check it and save it again.`
  if (status === 401 || status === 403) return `${name} refused the key (${status}). Check that it's right and still active.`
  if (status === 404) return `${name} doesn't know the model you picked. Choose another model in AI settings.`
  if (status === 429) return `${name} says you've hit your rate limit or quota. Wait a minute and try again${provider === 'gemini' ? ', or use a paid key for more' : ''}.`
  if (status >= 500) return `${name} is having trouble right now (${status}). Try again shortly.`
  return `${name} error ${status}${detail ? `: ${detail}` : ''}`
}

/** How long one request may take before we give up on it (and retry once). */
export let REQUEST_TIMEOUT_MS = 60_000
export function setRequestTimeoutForTests(ms: number) { REQUEST_TIMEOUT_MS = ms }

/** Waits, but stops early (with an AbortError) when the user presses Stop. */
function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) { reject(new DOMException('Aborted', 'AbortError')); return }
    const t = setTimeout(() => { signal?.removeEventListener('abort', onAbort); resolve() }, ms)
    const onAbort = () => { clearTimeout(t); reject(new DOMException('Aborted', 'AbortError')) }
    signal?.addEventListener('abort', onAbort, { once: true })
  })
}

export function timeoutMessage(provider: ProviderId, model: string): string {
  const name = providerInfo(provider).name
  const faster = provider === 'gemini' ? ' such as gemini-flash-lite-latest' : ''
  return `${name} didn't answer within ${Math.round(REQUEST_TIMEOUT_MS / 1000)} seconds (model ${model}). It may be busy: try again, or pick a faster model${faster} in AI settings.`
}

/** Errors that mean "busy right now", worth a retry and then another model. */
export const BUSY_STATUSES = [408, 429, 500, 503, 529]
/** Waits between retries of a busy model: about 2, 4 and 8 seconds, a little randomised. */
export let RETRY_BASE_MS = 2000
export function setRetryBaseForTests(ms: number) { RETRY_BASE_MS = ms }

async function post(cfg: AiConfig, model: string, body: unknown, signal?: AbortSignal, maxRetries = 3, opts: { url?: string; timeoutMs?: number } = {}): Promise<any> {
  const ep = endpoint(cfg, model)
  const url = opts.url ?? ep.url
  const headers = ep.headers
  const timeoutMs = opts.timeoutMs ?? REQUEST_TIMEOUT_MS
  // Retries on rate limits, server hiccups and one timeout, waiting as long as the provider asks.
  let timeouts = 0
  for (let attempt = 0; ; attempt++) {
    if (signal?.aborted) throw new DOMException('Aborted', 'AbortError')
    const capped = usage.capReached()
    if (capped) throw new AiError(capped, 429)
    usage.recordRequest()
    // Each request gets its own deadline, so a provider that never answers can't leave the
    // assistant on "Thinking…" forever. Stop still aborts it straight away.
    const ctl = new AbortController()
    let timedOut = false
    const timer = setTimeout(() => { timedOut = true; ctl.abort() }, timeoutMs)
    const onAbort = () => ctl.abort()
    signal?.addEventListener('abort', onAbort, { once: true })
    try {
      let res: Response
      let text: string
      try {
        res = await httpFetch(url, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body), signal: ctl.signal })
        if (res.ok) return await res.json()
        text = await res.text()
      } catch (e) {
        if (timedOut) {
          if (timeouts++ < 1) continue
          throw new AiError(timeoutMessage(cfg.provider, model), 408)
        }
        if ((e as Error).name === 'AbortError') throw e
        throw new AiError("Couldn't reach the AI service. Check your connection.")
      }
      const retryable = res.status === 429 || res.status === 503 || res.status === 529 || res.status === 500
      // With a backup key, a key that has run out goes straight to the backup instead of waiting.
      const switchKey = !!cfg.backupKey && isOutOfCredits(res.status, text)
      if (retryable && !switchKey && attempt < maxRetries) {
        const after = Number(res.headers.get('retry-after'))
        clearTimeout(timer)
        const backoff = RETRY_BASE_MS * 2 ** attempt * (0.8 + Math.random() * 0.4)
        await sleep(Number.isFinite(after) && after > 0 ? Math.min(after, 20) * 1000 : backoff, signal)
        continue
      }
      throw new AiError(explainError(cfg.provider, res.status, text), res.status, 0, isOutOfCredits(res.status, text))
    } finally {
      clearTimeout(timer)
      signal?.removeEventListener('abort', onAbort)
    }
  }
}

/** Models that turned out to refuse the thinking effort we sent; asked again without it. */
const noEffort = new Set<string>()
const EFFORT_ERROR = /thinking|effort|reasoning/i

/**
 * Sends with the chosen thinking effort. If the provider refuses it for this model (400 naming
 * thinking, effort or reasoning), sends again without, and remembers not to send it again.
 */
async function withEffort<T>(cfg: AiConfig, model: string, send: (effort?: string) => Promise<T>): Promise<T> {
  const key = `${cfg.provider}:${model}`
  const info = noEffort.has(key) ? null : staticEffort(cfg.provider, model)
  // A saved choice came from the live list in AI settings, which can know more levels than the table.
  const effort = noEffort.has(key) ? undefined : cfg.effort || info?.default
  if (!effort) return send(undefined)
  try {
    return await send(effort)
  } catch (e) {
    if (!(e instanceof AiError && e.status === 400 && EFFORT_ERROR.test(e.message))) throw e
    noEffort.add(key)
    return send(undefined)
  }
}

/**
 * Models to try, in order, when the chosen one stays busy (overloaded, rate-limited or not
 * answering). Each provider's list goes from the steadiest to the lightest; Claude only falls back to
 * cheaper models, never a pricier one.
 */
const FALLBACKS: Record<ProviderId, string[]> = {
  gemini: ['gemini-2.5-flash', 'gemini-flash-lite-latest', 'gemini-2.5-flash-lite'],
  openai: ['gpt-5.4-mini'],
  anthropic: ['claude-opus-5-5', 'claude-sonnet-5-5', 'claude-haiku-5-5'],
}
export function fallbackModels(provider: ProviderId, model: string): string[] {
  const list = FALLBACKS[provider]
  const at = list.indexOf(model)
  const rest = provider === 'anthropic' ? (at >= 0 ? list.slice(at + 1) : list.slice(1)) : list
  return rest.filter((m) => m !== model)
}

/** Models that were busy a moment ago, and until when to go straight to the next one. */
const busyUntil = new Map<string, number>()
const BUSY_FOR_MS = 2 * 60_000
export function resetBusyForTests() { busyUntil.clear() }
const isBusy = (provider: ProviderId, model: string) => (busyUntil.get(`${provider}:${model}`) ?? 0) > Date.now()

async function callOne(cfg: AiConfig, model: string, system: string, messages: AiMessage[], tools: ToolSpec[], json: boolean, signal: AbortSignal | undefined, retries: number, allowTools = true): Promise<ModelReply> {
  switch (cfg.provider) {
    case 'gemini': {
      const kind = staticEffort('gemini', model)?.kind ?? (cfg.effort && /^-?\d+$/.test(cfg.effort) ? 'budget' : 'level')
      return withEffort(cfg, model, async (e) => geminiReply(await post(cfg, model, geminiRequest(system, messages, tools, json, e ? { kind, value: e } : undefined, model, allowTools), signal, retries)))
    }
    case 'openai': return withEffort(cfg, model, async (e) => openaiReply(await post(cfg, model, openaiRequest(model, system, messages, tools, json, e, allowTools), signal, retries)))
    case 'anthropic': return withEffort(cfg, model, async (e) => anthropicReply(await post(cfg, model, anthropicRequest(model, system, messages, tools, json, e, allowTools), signal, retries)))
  }
}

/**
 * One model turn: sends the conversation and returns the reply's text and tool calls. When the
 * chosen model stays busy after its retries, tries the fallback models in turn (one retry each) and
 * says in the reply which model answered. A model that was busy is skipped for two minutes.
 */
async function callChain(cfg: AiConfig, system: string, messages: AiMessage[], tools: ToolSpec[], opts: { json?: boolean; signal?: AbortSignal; allowTools?: boolean }): Promise<ModelReply> {
  const chosen = cfg.model || providerInfo(cfg.provider).defaultModel
  const json = !!opts.json
  const allowTools = opts.allowTools !== false
  const all = [chosen, ...fallbackModels(cfg.provider, chosen)]
  const ready = all.filter((m) => !isBusy(cfg.provider, m))
  const order = ready.length ? ready : all
  let firstError: AiError | null = null
  const tried: string[] = []
  for (const model of order) {
    // The effort picked in settings is for the chosen model; a fallback uses its own default.
    const c = model === chosen ? cfg : { ...cfg, model, effort: undefined }
    try {
      const reply = await callOne(c, model, system, messages, tools, json, opts.signal, model === order[0] ? 3 : 1, allowTools)
      return { ...reply, model }
    } catch (e) {
      if (!(e instanceof AiError && BUSY_STATUSES.includes(e.status)) || (e.outOfCredits && cfg.backupKey)) throw e
      busyUntil.set(`${cfg.provider}:${model}`, Date.now() + BUSY_FOR_MS)
      firstError ??= e
      tried.push(model)
    }
  }
  const others = tried.filter((m) => m !== chosen)
  throw new AiError(`${firstError!.message}${others.length ? ` Also tried ${others.join(', ')}, which ${others.length > 1 ? 'were' : 'was'} busy too.` : ''}`, firstError!.status)
}

/** When the main key last ran out: for a while after, requests go straight to the backup key. */
let mainKeyOutUntil = 0
const MAIN_KEY_OUT_FOR_MS = 10 * 60_000
export function resetBackupKeyForTests() { mainKeyOutUntil = 0 }

/**
 * One model turn: sends the conversation and returns the reply's text and tool calls. Busy models
 * are retried and then swapped for fallback models (see callChain). If the key has run out of
 * credits or quota and a backup key is saved, the backup key answers instead (usedBackupKey), and
 * keeps answering for ten minutes before the main key is tried again.
 */
export async function callModel(cfg: AiConfig, system: string, messages: AiMessage[], tools: ToolSpec[] = [], opts: { json?: boolean; signal?: AbortSignal; allowTools?: boolean } = {}): Promise<ModelReply> {
  const backup = cfg.backupKey && cfg.backupKey !== cfg.apiKey ? { ...cfg, apiKey: cfg.backupKey, backupKey: undefined } : null
  if (backup && mainKeyOutUntil > Date.now()) return { ...(await callChain(backup, system, messages, tools, opts)), usedBackupKey: true }
  try {
    return await callChain(cfg, system, messages, tools, opts)
  } catch (e) {
    if (!(backup && e instanceof AiError && e.outOfCredits)) throw e
    mainKeyOutUntil = Date.now() + MAIN_KEY_OUT_FOR_MS
    return { ...(await callChain(backup, system, messages, tools, opts)), usedBackupKey: true }
  }
}

/**
 * The models a key can chat with, from the provider's own list (what `client.models.list()` prints),
 * without ones that only embed, draw, speak or transcribe. The -latest aliases come first, then
 * newest versions first.
 */
export function chatModels(provider: ProviderId, raw: any[]): string[] {
  let ids: string[]
  if (provider === 'gemini') {
    ids = raw.filter((m) => (m.supportedGenerationMethods ?? []).includes('generateContent')).map((m) => String(m.name).replace(/^models\//, ''))
      .filter((id) => /^gemini-/.test(id) && !/embedding|tts|image|audio|live|aqa|robotics|computer-use/.test(id))
  } else if (provider === 'openai') {
    ids = raw.map((m) => String(m.id)).filter((id) => /^(gpt-|o\d|chatgpt)/.test(id) && !/audio|realtime|tts|transcribe|image|search|embedding|instruct/.test(id))
  } else {
    ids = raw.map((m) => String(m.id)).filter((id) => /^claude-/.test(id))
  }
  const latest = (id: string) => (/-latest$/.test(id) ? 0 : 1)
  return [...new Set(ids)].sort((a, b) => latest(a) - latest(b) || b.localeCompare(a, 'en', { numeric: true }))
}

/** Checks a key without spending any quota: lists the provider's models (all pages). */
export async function testKey(provider: ProviderId, apiKey: string): Promise<{ ok: true; models: string[] } | { ok: false; reason: string }> {
  const headers: Record<string, string> = provider === 'gemini'
    ? { 'x-goog-api-key': apiKey }
    : provider === 'openai'
      ? { Authorization: `Bearer ${apiKey}` }
      : { 'x-api-key': apiKey, 'anthropic-version': '2023-06-01', 'anthropic-dangerous-direct-browser-access': 'true' }
  const raw: any[] = []
  let page = ''
  for (let i = 0; i < 10; i++) {
    const url = provider === 'gemini'
      ? `https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000${page ? `&pageToken=${encodeURIComponent(page)}` : ''}`
      : provider === 'openai'
        ? 'https://api.openai.com/v1/models'
        : `https://api.anthropic.com/v1/models?limit=1000${page ? `&after_id=${encodeURIComponent(page)}` : ''}`
    let res: Response
    try { res = await httpFetch(url, { headers }) } catch { return { ok: false, reason: "Couldn't reach the AI service. Check your connection." } }
    const text = await res.text()
    if (!res.ok) return { ok: false, reason: explainError(provider, res.status, text) }
    let j: any
    try { j = JSON.parse(text) } catch { break }
    raw.push(...(provider === 'gemini' ? j.models ?? [] : j.data ?? []))
    page = provider === 'gemini' ? j.nextPageToken ?? '' : provider === 'anthropic' && j.has_more ? j.last_id ?? '' : ''
    if (!page) break
  }
  return { ok: true, models: chatModels(provider, raw) }
}

// ---------------- Web research ----------------
// One request in which the model searches the web itself (Gemini: Google Search grounding; OpenAI:
// the Responses API web_search tool; Claude: the web_search server tool) and answers in text. Same
// on Android (AiProviders.research).

export interface WebSource { title: string; url: string }
export interface ResearchReply {
  text: string
  /** Pages the provider says it used, most cited first. */
  sources: WebSource[]
  /** What it searched for. */
  queries: string[]
  /** Gemini only: the Google Search suggestions widget, which has to be shown with grounded answers. */
  searchWidget: string | null
  model: string
  /** True when the backup key answered because the main key ran out of credits or quota. */
  usedBackupKey?: boolean
}

/** Research can take a few searches, so it gets longer than a normal turn. */
export let RESEARCH_TIMEOUT_MS = 150_000
export function setResearchTimeoutForTests(ms: number) { RESEARCH_TIMEOUT_MS = ms }

function addSource(list: WebSource[], url: unknown, title: unknown) {
  if (typeof url !== 'string' || !/^https?:\/\//.test(url) || list.some((s) => s.url === url)) return
  list.push({ url, title: typeof title === 'string' && title.trim() ? title.trim() : hostOf(url) })
}
export function hostOf(url: string): string {
  try { return new URL(url).hostname.replace(/^www\./, '') } catch { return url }
}

export function geminiResearchRequest(system: string, text: string) {
  return {
    systemInstruction: { parts: [{ text: system }] },
    contents: [{ role: 'user', parts: [{ text }] }],
    tools: [{ google_search: {} }],
    generationConfig: { maxOutputTokens: MAX_TOKENS },
  }
}
export function geminiResearchReply(data: any): Omit<ResearchReply, 'model'> {
  const r = geminiReply(data)
  const meta = data?.candidates?.[0]?.groundingMetadata ?? {}
  const sources: WebSource[] = []
  for (const c of meta.groundingChunks ?? []) addSource(sources, c?.web?.uri, c?.web?.title)
  return { text: r.text, sources, queries: (meta.webSearchQueries ?? []).map(String), searchWidget: meta.searchEntryPoint?.renderedContent ?? null }
}

export function openaiResearchRequest(model: string, system: string, text: string) {
  return { model, instructions: system, input: text, tools: [{ type: 'web_search' }] }
}
export function openaiResearchReply(data: any): Omit<ResearchReply, 'model'> {
  const sources: WebSource[] = []
  const queries: string[] = []
  let text = ''
  for (const item of data?.output ?? []) {
    if (item?.type === 'web_search_call' && item.action?.query) queries.push(String(item.action.query))
    if (item?.type === 'message') {
      for (const c of item.content ?? []) {
        if (c?.type === 'refusal') throw new AiError(String(c.refusal))
        if (c?.type !== 'output_text') continue
        text += c.text ?? ''
        for (const a of c.annotations ?? []) if (a?.type === 'url_citation') addSource(sources, a.url, a.title)
      }
    }
  }
  if (!text) throw new AiError('OpenAI sent back an empty answer.')
  return { text, sources, queries, searchWidget: null }
}

/** Claude 4.6 and later get the web search with dynamic filtering; older ones the basic tool. */
export function anthropicSearchTool(model: string) {
  const modern = /^claude-(fable|mythos|opus-5|sonnet-5|haiku-5|opus-4-[6-9]|sonnet-4-6)/.test(model)
  return { type: modern ? 'web_search_20260318' : 'web_search_20250305', name: 'web_search', max_uses: 6 }
}
export function anthropicResearchRequest(model: string, system: string, messages: { role: string; content: unknown }[]) {
  const body: Record<string, unknown> = { model, max_tokens: MAX_TOKENS, system, messages, tools: [anthropicSearchTool(model)] }
  if (/^claude-(opus|sonnet|haiku|fable)-5/.test(model)) body.output_config = { effort: 'medium' }
  return body
}
export function anthropicResearchReply(content: any[]): Omit<ResearchReply, 'model'> {
  const cited: WebSource[] = []
  const seen: WebSource[] = []
  const queries: string[] = []
  let text = ''
  for (const b of content) {
    if (b?.type === 'server_tool_use' && b.input?.query) queries.push(String(b.input.query))
    if (b?.type === 'web_search_tool_result' && Array.isArray(b.content)) for (const r of b.content) addSource(seen, r?.url, r?.title)
    if (b?.type === 'text') {
      text += b.text ?? ''
      for (const c of b.citations ?? []) addSource(cited, c?.url, c?.title)
    }
  }
  const sources = [...cited]
  for (const s of seen) addSource(sources, s.url, s.title)
  return { text, sources, queries, searchWidget: null }
}

async function researchOne(cfg: AiConfig, model: string, system: string, text: string, signal: AbortSignal | undefined, retries: number): Promise<Omit<ResearchReply, 'model'>> {
  const opts = { timeoutMs: RESEARCH_TIMEOUT_MS }
  switch (cfg.provider) {
    case 'gemini': return geminiResearchReply(await post(cfg, model, geminiResearchRequest(system, text), signal, retries, opts))
    case 'openai': return openaiResearchReply(await post(cfg, model, openaiResearchRequest(model, system, text), signal, retries, { ...opts, url: 'https://api.openai.com/v1/responses' }))
    case 'anthropic': {
      // A long research turn can pause; send it back to let Claude carry on (a few times at most).
      const messages: { role: string; content: unknown }[] = [{ role: 'user', content: [{ type: 'text', text }] }]
      const all: any[] = []
      for (let i = 0; i < 4; i++) {
        const data = await post(cfg, model, anthropicResearchRequest(model, system, messages), signal, retries, opts)
        if (data?.stop_reason === 'refusal') throw new AiError('Claude declined this request.')
        const content: any[] = data?.content ?? []
        all.push(...content)
        if (data?.stop_reason !== 'pause_turn') break
        messages.push({ role: 'assistant', content })
      }
      return anthropicResearchReply(all)
    }
  }
}

async function researchChain(cfg: AiConfig, system: string, text: string, signal?: AbortSignal): Promise<ResearchReply> {
  const chosen = cfg.model || providerInfo(cfg.provider).defaultModel
  const all = [chosen, ...fallbackModels(cfg.provider, chosen)]
  const filtered = all.filter((m, i) => i === 0 || !isBusy(cfg.provider, m))
  const order = filtered.length ? filtered : all
  let first: AiError | null = null
  for (const model of order) {
    try {
      return { ...(await researchOne(cfg, model, system, text, signal, model === chosen ? 2 : 1)), model }
    } catch (e) {
      if (!(e instanceof AiError && BUSY_STATUSES.includes(e.status)) || (e.outOfCredits && cfg.backupKey)) throw e
      busyUntil.set(`${cfg.provider}:${model}`, Date.now() + BUSY_FOR_MS)
      first ??= e
    }
  }
  throw first!
}

/**
 * Asks the model to research [text] on the web; falls back to the next model when one is busy,
 * and switches to [AiConfig.backupKey] when the main key runs out of credits or quota (matching
 * [callModel]).
 */
export async function research(cfg: AiConfig, system: string, text: string, signal?: AbortSignal): Promise<ResearchReply> {
  const backup = cfg.backupKey && cfg.backupKey !== cfg.apiKey ? { ...cfg, apiKey: cfg.backupKey, backupKey: undefined } : null
  if (backup && mainKeyOutUntil > Date.now()) return { ...(await researchChain(backup, system, text, signal)), usedBackupKey: true }
  try {
    return await researchChain(cfg, system, text, signal)
  } catch (e) {
    if (!(backup && e instanceof AiError && e.outOfCredits)) throw e
    mainKeyOutUntil = Date.now() + MAIN_KEY_OUT_FOR_MS
    return { ...(await researchChain(backup, system, text, signal)), usedBackupKey: true }
  }
}
