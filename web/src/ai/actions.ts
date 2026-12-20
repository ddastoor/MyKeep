// Every action the AI assistant can take, with a preset for each, from testdata/ai-actions.json,
// the list Android reads too (AiActions.kt). A test fails if a tool or action has no entry here.
import catalog from '../../../testdata/ai-actions.json'

export interface AiAction { tool: string; action?: string; group: string; preset: string }
export const ACTIONS: AiAction[] = catalog.actions
export const ACTION_GROUPS: string[] = catalog.groups

/** The presets of every action, in catalog order, each once. */
export function actionPresets(): string[] { return [...new Set(ACTIONS.map((a) => a.preset))] }

/** Groups of the presets that fit a note opened in the assistant ("this note"). */
export function contextGroups(noteType: 'TEXT' | 'CHECKLIST' | null): string[] {
  if (!noteType) return []
  return noteType === 'CHECKLIST' ? ['Checklists', 'Merge & split'] : ['Write & edit', 'Merge & split']
}

// ---------------- Most used ----------------
const USE_KEY = 'mykeep.presetUses'
function uses(): Record<string, number> { try { return JSON.parse(localStorage.getItem(USE_KEY) ?? '{}') as Record<string, number> } catch { return {} } }
/** Counts a preset as used, so the ones used most come first. */
export function notePresetUse(text: string) {
  const u = uses()
  u[text] = (u[text] ?? 0) + 1
  try { localStorage.setItem(USE_KEY, JSON.stringify(u)) } catch { /* storage full or blocked */ }
}
/** Most used first; the rest keep their order. */
export function byUse<T>(list: T[], text: (x: T) => string): T[] {
  const u = uses()
  return list.map((x, i) => ({ x, i, n: u[text(x)] ?? 0 })).sort((a, b) => b.n - a.n || a.i - b.i).map((y) => y.x)
}
/** Presets matching every word of [query], across [groups]. */
export function searchPresets<T extends { text: string }>(groups: { prompts: T[] }[], query: string): T[] {
  const words = query.toLowerCase().split(/\s+/).filter(Boolean)
  if (!words.length) return []
  const seen = new Set<string>()
  return groups.flatMap((g) => g.prompts).filter((p) => { const t = p.text.toLowerCase(); if (seen.has(p.text) || !words.every((w) => t.includes(w))) return false; seen.add(p.text); return true })
}
