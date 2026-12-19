// Time and place reminders while the tab is open (browsers can't wake a closed page).
import * as store from './store'
import * as db from './db'
import { isPrivate, type Note } from './model'

let fired = new Set<string>()
let watchId: number | null = null

function key(n: Note) {
  return `${n.id}@${n.reminderTimeMillis}`
}

function notify(n: Note, why: string) {
  const title = isPrivate(n) ? 'MyKeep reminder' : n.title || 'MyKeep reminder'
  const body = isPrivate(n) ? 'A locked note has a reminder.' : why + (n.body ? `\n${n.body.slice(0, 120)}` : '')
  store.toast(`Reminder: ${title}`, { label: 'Open', run: () => { location.hash = `#/notes?note=${n.id}` } })
  if (typeof Notification !== 'undefined' && Notification.permission === 'granted') {
    try {
      const notif = new Notification(title, { body, icon: `${import.meta.env.BASE_URL}icon-192.png`, tag: n.id })
      notif.onclick = () => { window.focus(); location.hash = `#/notes?note=${n.id}`; notif.close() }
    } catch { /* some browsers only allow notifications from a service worker */ }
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
  fired = new Set((await db.kvGet<string[]>('firedReminders')) ?? [])
  // Reminders that were already overdue when the app opened are not re-announced.
  const now = Date.now()
  for (const n of store.getState().stored) if (n.reminderTimeMillis != null && n.reminderTimeMillis < now - 12 * 3_600_000) fired.add(key(n))
  void tick()
  setInterval(() => void tick(), 15_000)
}
