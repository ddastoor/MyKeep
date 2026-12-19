// Time and place reminders while the tab is open (browsers can't wake a closed page).
import * as store from './store'
import * as db from './db'
import { isPrivate, type Note } from './model'
import { snoozeOptions, snoozeTime, type SnoozeId } from './domain/timeSavers'

let fired = new Set<string>()
let watchId: number | null = null

function key(n: Note) {
  return `${n.id}@${n.reminderTimeMillis}`
}

function notify(n: Note, why: string) {
  const title = isPrivate(n) ? 'MyKeep reminder' : n.title || 'MyKeep reminder'
  const body = isPrivate(n) ? 'A locked note has a reminder.' : why + (n.body ? `\n${n.body.slice(0, 120)}` : '')
  // In-app card with Open and snooze buttons; stays until it is answered.
  if (n.reminderTimeMillis != null && why === 'Reminder') store.showAlert(n.id)
  else store.toast(`${why}: ${title}`, { label: 'Open', run: () => { location.hash = `#/notes?note=${n.id}` } })
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return
  const icon = `${import.meta.env.BASE_URL}icon-192.png`
  const plain = () => {
    try {
      const notif = new Notification(title, { body, icon, tag: n.id })
      notif.onclick = () => { window.focus(); location.hash = `#/notes?note=${n.id}`; notif.close() }
    } catch { /* some browsers only allow notifications from a service worker */ }
  }
  // Through the service worker the notification can carry snooze buttons (Chrome, Edge).
  const reg = 'serviceWorker' in navigator ? navigator.serviceWorker.controller && navigator.serviceWorker.ready : null
  if (!reg) { plain(); return }
  void reg.then((r) => r.showNotification(title, {
    body, icon, tag: n.id,
    data: { noteId: n.id, url: `${location.origin}${location.pathname}#/notes?note=${n.id}` },
    // `actions` isn't in every TypeScript DOM version yet.
    ...({ actions: snoozeOptions().filter((o) => o.id !== 'evening').map((o) => ({ action: `snooze:${o.id}`, title: o.id === '1h' ? 'Snooze 1 hour' : 'Tomorrow' })) } as object),
  })).catch(plain)
}

/** Snooze buttons pressed on a system notification arrive here from the service worker. */
export function handleNotificationAction(noteId: string, action: string) {
  const m = /^snooze:(1h|evening|tomorrow)$/.exec(action)
  if (m) {
    const id = m[1] as SnoozeId
    const label = snoozeOptions().find((o) => o.id === id)?.label ?? 'In 1 hour'
    void store.snoozeReminder(noteId, snoozeTime(id), label)
  } else {
    store.dismissAlert(noteId)
    location.hash = `#/notes?note=${noteId}`
  }
}

async function tick() {
  const s = store.getState()
  if (!s.ready || !s.settings.remindersEnabled) return
  const now = Date.now()
  let changed = false
  for (const stored of s.stored) {
    if (stored.reminderTimeMillis == null || stored.isTrashed) continue
    const k = key(stored)
    if (fired.has(k)) continue
    // Fire reminders that came due in the last 12 hours; older ones are just marked as seen.
    if (stored.reminderTimeMillis <= now) {
      if (now - stored.reminderTimeMillis < 12 * 3_600_000) notify(store.display(stored), 'Reminder')
      fired.add(k)
      changed = true
    }
  }
  if (changed) await db.kvSet('firedReminders', [...fired].slice(-500))
  await store.processRecurringResets()
  updateGeofences()
}

function distanceMeters(a: GeolocationCoordinates, lat: number, lng: number) {
  const R = 6371000
  const dLat = ((lat - a.latitude) * Math.PI) / 180
  const dLng = ((lng - a.longitude) * Math.PI) / 180
  const x = Math.sin(dLat / 2) ** 2 + Math.cos((a.latitude * Math.PI) / 180) * Math.cos((lat * Math.PI) / 180) * Math.sin(dLng / 2) ** 2
  return 2 * R * Math.asin(Math.sqrt(x))
}

const inside = new Set<string>()
function updateGeofences() {
  const active = store.getState().stored.filter((n) => n.isGeofenceActive && n.locationLat != null && n.locationLng != null && !n.isTrashed)
  if (!active.length || !navigator.geolocation) {
    if (watchId != null) { navigator.geolocation.clearWatch(watchId); watchId = null }
    return
  }
  if (watchId != null) return
  watchId = navigator.geolocation.watchPosition((pos) => {
    for (const n of store.getState().stored.filter((x) => x.isGeofenceActive && x.locationLat != null && x.locationLng != null && !x.isTrashed)) {
      const d = distanceMeters(pos.coords, n.locationLat!, n.locationLng!)
      const isIn = d <= (n.locationRadiusMeters || 150)
      if (isIn && !inside.has(n.id)) { inside.add(n.id); notify(store.display(n), `You're near ${n.locationName || 'the place'}`) }
      if (!isIn) inside.delete(n.id)
    }
  }, () => undefined, { enableHighAccuracy: false, maximumAge: 60_000 })
}

export async function startReminders() {
  navigator.serviceWorker?.addEventListener('message', (e) => {
    const d = e.data as { type?: string; noteId?: string; action?: string } | null
    if (d?.type === 'mykeep-notification' && d.noteId) handleNotificationAction(d.noteId, d.action ?? '')
  })
  // Opened from a notification while no MyKeep tab was open: #/notes?note=…&snooze=1h
  const hashQuery = new URLSearchParams(location.hash.split('?')[1] ?? '')
  const snoozeParam = hashQuery.get('snooze')
  if (snoozeParam && hashQuery.get('note')) {
    handleNotificationAction(hashQuery.get('note')!, `snooze:${snoozeParam}`)
    history.replaceState(null, '', location.pathname + '#/notes')
  }
  fired = new Set((await db.kvGet<string[]>('firedReminders')) ?? [])
  // Reminders that were already overdue when the app opened are not re-announced.
  const now = Date.now()
  for (const n of store.getState().stored) if (n.reminderTimeMillis != null && n.reminderTimeMillis < now - 12 * 3_600_000) fired.add(key(n))
  void tick()
  setInterval(() => void tick(), 15_000)
}
