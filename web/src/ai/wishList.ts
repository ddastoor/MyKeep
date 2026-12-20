// The AI wish list: steps the assistant was asked to do but the app can't do yet, kept on this
// device so the user can see what is worth building next. Same list on Android (AiWishList.kt).
export interface Wish { step: string; request: string; at: number }

const KEY = 'mykeep.aiWishList'
const MAX = 100
const listeners = new Set<() => void>()
let cache: Wish[] | null = null

export function wishes(): Wish[] {
  if (cache) return cache
  try { cache = JSON.parse(localStorage.getItem(KEY) ?? '[]') as Wish[] } catch { cache = [] }
  if (!Array.isArray(cache)) cache = []
  return cache
}
function write(list: Wish[]) {
  cache = list
  try { localStorage.setItem(KEY, JSON.stringify(list)) } catch { /* storage full or blocked */ }
  listeners.forEach((l) => l())
}
/** Adds steps (newest first); a step already on the list moves to the top. */
export function addWishes(steps: string[], request: string, now = Date.now()) {
  if (!steps.length) return
  const lower = new Set(steps.map((s) => s.toLowerCase()))
  write([...steps.map((step) => ({ step, request, at: now })), ...wishes().filter((w) => !lower.has(w.step.toLowerCase()))].slice(0, MAX))
}
export function removeWish(step: string) { write(wishes().filter((w) => w.step !== step)) }
export function clearWishes() { write([]) }
export function subscribeWishes(l: () => void) { listeners.add(l); return () => { listeners.delete(l) } }
