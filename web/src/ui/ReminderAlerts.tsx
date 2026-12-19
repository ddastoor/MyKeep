// Due reminders as cards with Open and snooze buttons (1 hour, this evening, tomorrow morning),
// the web counterpart of the phone's reminder notification buttons.
import * as store from '../store'
import { isPrivate } from '../model'
import { snoozeOptions } from '../domain/timeSavers'
import { Icon } from './Icon'
import { openNote } from './common'

export function ReminderAlerts() {
  const alerts = store.useStore((s) => s.alerts)
  const stored = store.useStore((s) => s.stored)
  const notes = alerts.map((id) => stored.find((n) => n.id === id)).filter((n) => n && !n.isTrashed)
  if (!notes.length) return null
  const options = snoozeOptions()
  return (
    <div className="alerts" aria-live="assertive">
      {notes.map((stored) => {
        const n = store.display(stored!)
        const title = isPrivate(n) && !store.isOpen(stored!) ? 'Locked note' : n.title.trim() || n.body.split('\n')[0].slice(0, 60) || 'Reminder'
        return (
          <div key={n.id} className="alert" role="alertdialog" aria-label={`Reminder: ${title}`} data-testid="reminder-alert">
            <div className="alert-head">
              <Icon name="alarm" size={20} />
              <div className="grow">
                <div className="alert-title">{title}</div>
                <div className="muted small">Reminder</div>
              </div>
              <button type="button" className="icon-btn sm" aria-label="Dismiss reminder" onClick={() => store.dismissAlert(n.id)}><Icon name="close" size={18} /></button>
            </div>
            <div className="alert-actions">
              <button type="button" className="btn text" onClick={() => { store.dismissAlert(n.id); openNote(n.id) }}>Open</button>
              {options.map((o) => (
                <button key={o.id} type="button" className="btn text" data-testid={`snooze-${o.id}`} title={`Snooze until ${new Date(o.at).toLocaleString([], { weekday: 'short', hour: 'numeric', minute: '2-digit' })}`}
                  onClick={() => void store.snoozeReminder(n.id, o.at, o.label)}>
                  <Icon name="snooze" size={16} /><span>{o.id === '1h' ? '1 hour' : o.id === 'evening' ? 'This evening' : 'Tomorrow'}</span>
                </button>
              ))}
            </div>
          </div>
        )
      })}
    </div>
  )
}
