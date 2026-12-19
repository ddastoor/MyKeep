// Port of com.example.domain.WhenDone: what happens when a note is done. A note is done when Mark
// done is used, when the last checklist item is ticked, or when its end date passes. Then it is
// kept, archived, or (self-destruct) moved to Trash 24 hours later unless the user taps Keep.
// Self-destruct never deletes for good, and pinned, locked or sensitive notes ask first.
import type { Note } from '../model'

export const ARCHIVE = 'ARCHIVE'
export const SELF_DESTRUCT = 'SELF_DESTRUCT'
export const GRACE_MS = 24 * 60 * 60 * 1000

export type Choice = 'KEEP' | 'ARCHIVE' | 'SELF_DESTRUCT'
export const CHOICES: { value: Choice; label: string; explain: string }[] = [
  { value: 'KEEP', label: 'Keep', explain: 'The note stays where it is.' },
  { value: 'ARCHIVE', label: 'Archive', explain: 'The note moves to Archive.' },
  {
    value: 'SELF_DESTRUCT', label: 'Self-destruct',
    explain: 'The note moves to Trash 24 hours later, unless you tap Keep. You can still restore it from Trash. Pinned, locked and password-protected notes ask first.',
  },
]
export const choiceOf = (stored: string | null): Choice => (stored === ARCHIVE ? 'ARCHIVE' : stored === SELF_DESTRUCT ? 'SELF_DESTRUCT' : 'KEEP')
export const storedValue = (c: Choice): string | null => (c === 'KEEP' ? null : c)

export type Decision = { kind: 'nothing' } | { kind: 'archive' } | { kind: 'countdown'; destructAt: number } | { kind: 'ask' }

export const needsAsking = (n: Note) => n.isPinned || n.isLocked || !!n.sensitiveKey

export function isChecklistComplete(n: Note): boolean {
  return n.noteType === 'CHECKLIST' && n.checklist.length > 0 && n.checklist.every((c) => c.isChecked)
}

/** True when the note just became done by itself: every item ticked, or its end date passed. */
export function isDue(n: Note, now: number): boolean {
  if (n.whenDone == null || n.doneAt != null || n.isTrashed || n.isArchived) return false
  const expired = n.expiresAt != null && n.expiresAt <= now
  return expired || isChecklistComplete(n)
}

export function decide(n: Note, now: number): Decision {
  if (n.whenDone === ARCHIVE) return { kind: 'archive' }
  if (n.whenDone === SELF_DESTRUCT) return needsAsking(n) ? { kind: 'ask' } : { kind: 'countdown', destructAt: now + GRACE_MS }
  return { kind: 'nothing' }
}

/** "Self-destructs in 23 h", "in 40 min", or "soon" once the time has passed. */
export function countdownLabel(destructAt: number, now: number): string {
  const left = destructAt - now
  const minutes = Math.floor((left + 59_999) / 60_000)
  if (left <= 0) return 'Self-destructs soon'
  if (minutes < 60) return `Self-destructs in ${minutes} min`
  return `Self-destructs in ${Math.floor((minutes + 59) / 60)} h`
}

/** Short badge for note cards, e.g. "23 h" or "40 min". */
export const countdownBadge = (destructAt: number, now: number) =>
  countdownLabel(destructAt, now).replace('Self-destructs in ', '').replace('Self-destructs soon', 'soon')

export function summary(n: Note): string | null {
  if (n.whenDone === ARCHIVE) return 'Archives when done'
  if (n.whenDone === SELF_DESTRUCT) return 'Self-destructs when done'
  return null
}
