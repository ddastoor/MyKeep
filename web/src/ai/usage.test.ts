import { beforeEach, describe, expect, it } from 'vitest'
import * as usage from './usage'

describe('AI usage meter', () => {
  beforeEach(() => localStorage.clear())
  it('counts requests per local day', () => {
    const d1 = new Date(2026, 11, 20, 9)
    usage.recordRequest(d1)
    usage.recordRequest(d1)
    expect(usage.getUsage(d1).count).toBe(2)
    expect(usage.getUsage(new Date(2026, 11, 21, 0, 1)).count).toBe(0)
  })
  it('labels against the limit', () => {
    expect(usage.usageLabel({ day: 'x', count: 1 }, { dailyLimit: 0, capAtLimit: false })).toBe('1 request today')
    expect(usage.usageLabel({ day: 'x', count: 3 }, { dailyLimit: 20, capAtLimit: false })).toBe('3 of 20 requests today')
  })
  it('stops at the cap only when the cap is on', () => {
    const now = new Date(2026, 11, 20, 9)
    usage.setUsageSettings({ dailyLimit: 2, capAtLimit: false })
    usage.recordRequest(now); usage.recordRequest(now)
    expect(usage.capReached(now)).toBeNull()
    usage.setUsageSettings({ dailyLimit: 2, capAtLimit: true })
    expect(usage.capReached(now)).toContain('daily AI cap of 2')
    expect(usage.capReached(new Date(2026, 11, 21, 9))).toBeNull()
  })
})
