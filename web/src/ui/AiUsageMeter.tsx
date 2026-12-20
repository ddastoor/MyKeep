import { useEffect, useState } from 'react'
import * as usage from '../ai/usage'
import type { ProviderId } from '../ai/providers'

function useUsage() {
  const [, setTick] = useState(0)
  useEffect(() => {
    const off = usage.onUsageChange(() => setTick((t) => t + 1))
    // The day can roll over while the screen is open.
    const t = setInterval(() => setTick((x) => x + 1), 60_000)
    return () => { off(); clearInterval(t) }
  }, [])
  return { day: usage.getUsage(), settings: usage.getUsageSettings() }
}

/** The small "12 of 20 requests today" line on the AI screen. */
export function AiUsageBadge() {
  const { day, settings } = useUsage()
  const full = settings.dailyLimit > 0 && day.count >= settings.dailyLimit
  return (
    <span className={`small ${full ? 'error-text' : 'muted'}`} data-testid="ai-usage-badge" title="AI requests sent from this device today">
      {usage.usageLabel(day, settings)}{full && settings.capAtLimit ? ' · capped' : ''}
    </span>
  )
}

/** The usage meter and daily cap in AI settings. Same controls as Android. */
export function AiUsageSettings({ provider }: { provider: ProviderId }) {
  const { day, settings } = useUsage()
  const [limit, setLimit] = useState(settings.dailyLimit ? String(settings.dailyLimit) : '')
  const pct = settings.dailyLimit > 0 ? Math.min(100, Math.round((day.count / settings.dailyLimit) * 100)) : 0
  return (
    <div data-testid="ai-usage-settings">
      <h3 className="section-label">Usage today</h3>
      <p style={{ margin: '4px 0' }} data-testid="ai-usage-count"><b>{usage.usageLabel(day, settings)}</b> from this device</p>
      {settings.dailyLimit > 0 && (
        <div className="usage-meter" role="meter" aria-label="AI requests used today" aria-valuemin={0} aria-valuemax={settings.dailyLimit} aria-valuenow={day.count}>
          <span style={{ width: `${pct}%` }} className={pct >= 100 ? 'full' : pct >= 80 ? 'high' : ''} />
        </div>
      )}
      <label className="field"><span>Daily limit (requests)</span>
        <input className="input" inputMode="numeric" placeholder="None" value={limit} data-testid="ai-usage-limit"
          onChange={(e) => { const v = e.target.value.replace(/\D/g, '').slice(0, 6); setLimit(v); usage.setUsageSettings({ ...settings, dailyLimit: Number(v) || 0 }) }} />
      </label>
      <p className="muted small" style={{ marginTop: 2 }}>
        {provider === 'gemini'
          ? <>Put your free tier's requests per day here. Google changes these limits and they differ by model: see <a href="https://ai.google.dev/gemini-api/docs/rate-limits" target="_blank" rel="noopener noreferrer">Gemini rate limits</a> or your AI Studio usage page.</>
          : 'Set a number to see how much of it you have used, for example to keep a paid key\'s spending in check.'}
      </p>
      <label className="row"><input type="checkbox" checked={settings.capAtLimit} disabled={!settings.dailyLimit} data-testid="ai-usage-cap"
        onChange={(e) => usage.setUsageSettings({ ...settings, capAtLimit: e.target.checked })} /> <span>Stop AI requests when the daily limit is reached</span></label>
    </div>
  )
}
