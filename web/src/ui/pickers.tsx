import * as whenDone from '../domain/whenDone'
import { useMemo, useState } from 'react'
import * as store from '../store'
import { NOTE_COLORS, TAG_PALETTE, tagColorCss, type Note, type Tag } from '../model'
import { DAY_NAMES, describeRecurrence, parseRecurrence, type Recurrence } from '../domain/notes'
import { parseSmartDate } from '../domain/smartDate'
import { Icon } from './Icon'
import { Dialog } from './common'
import { followUpOptions } from '../domain/insights'

export function ColorPicker({ value, dark, onPick }: { value: string | null; dark: boolean; onPick: (key: string) => void }) {
  return (
    <div className="swatches" role="radiogroup" aria-label="Note color">
      {NOTE_COLORS.map((c) => (
        <button key={c.key} type="button" role="radio" aria-checked={value === c.key} aria-label={c.name} title={c.name}
          className={`swatch${value === c.key ? ' selected' : ''}`}
          style={{ background: dark ? c.darkBg : c.lightBg, borderColor: value === c.key ? undefined : dark ? c.darkBorder : c.lightBorder }}
          onClick={() => onPick(c.key)}>
          {value === c.key && <Icon name="check" size={18} />}
        </button>
      ))}
    </div>
  )
}

/** Tags as an indented tree, parents first. */
export function flattenTags(tags: Tag[]): { tag: Tag; depth: number }[] {
  const kids = new Map<string | null, Tag[]>()
  const ids = new Set(tags.map((t) => t.id))
  for (const t of tags) {
    const p = t.parentId && ids.has(t.parentId) ? t.parentId : null
    kids.set(p, [...(kids.get(p) ?? []), t])
  }
  const out: { tag: Tag; depth: number }[] = []
  const seen = new Set<string>()
  const visit = (p: string | null, depth: number) => {
    for (const t of (kids.get(p) ?? []).sort((a, b) => a.name.localeCompare(b.name))) {
      if (seen.has(t.id)) continue
      seen.add(t.id)
      out.push({ tag: t, depth })
      visit(t.id, depth + 1)
    }
  }
  visit(null, 0)
  return out
}

export function TagPicker({ noteIds }: { noteIds: string[] }) {
  const tags = store.useStore((s) => s.tags)
  const stored = store.useStore((s) => s.stored)
  const [q, setQ] = useState('')
  const notes = stored.filter((n) => noteIds.includes(n.id))
  const flat = useMemo(() => flattenTags(tags), [tags])
  const shown = q.trim() ? flat.filter(({ tag }) => store.tagPath(tag.id, tags).toLowerCase().includes(q.trim().toLowerCase())) : flat
  const exact = flat.some(({ tag }) => store.tagPath(tag.id, tags).replace(/ › /g, '/').toLowerCase() === q.trim().toLowerCase())
  return (
    <div data-testid="tag-picker">
      <div className="row">
        <input className="input" placeholder="Find or create, e.g. Work/Projects/Q4" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Tag name"
          onKeyDown={async (e) => {
            if (e.key === 'Enter' && q.trim() && !exact) {
              const t = await store.ensureTagPath(q.trim())
              if (t) await store.setNoteTags(noteIds, t.id, true)
              setQ('')
            }
          }} />
      </div>
      {q.trim() && !exact && (
        <button type="button" className="btn tonal" style={{ marginTop: 10 }} onClick={async () => {
          const t = await store.ensureTagPath(q.trim())
          if (t) await store.setNoteTags(noteIds, t.id, true)
          setQ('')
        }}><Icon name="add" size={18} /><span>Create “{q.trim()}”</span></button>
      )}
      <div style={{ marginTop: 10 }}>
        {shown.map(({ tag, depth }) => {
          const on = notes.length > 0 && notes.every((n) => n.tagIds.includes(tag.id))
          return (
            <label key={tag.id} className="tag-row" style={{ paddingInlineStart: 4 + depth * 20 }}>
              <input type="checkbox" checked={on} onChange={() => store.setNoteTags(noteIds, tag.id, !on)} />
              <span className="tag-dot" style={{ background: tagColorCss(tag.colorHex) }} />
              <span className="name">{tag.name}</span>
            </label>
          )
        })}
        {flat.length === 0 && !q && <p className="muted">No tags yet. Type a name above to create one. Use / for sub-tags.</p>}
      </div>
    </div>
  )
}

export function TagColorPicker({ value, onPick }: { value: number; onPick: (c: number) => void }) {
  return (
    <div className="swatches">
      {TAG_PALETTE.map((c) => (
        <button key={c} type="button" className={`swatch${value === c ? ' selected' : ''}`} style={{ background: tagColorCss(c) }}
          aria-label={`Tag color ${tagColorCss(c)}`} onClick={() => onPick(c)}>
          {value === c && <Icon name="check" size={18} className="on-dark" />}
        </button>
      ))}
    </div>
  )
}

function toLocalInput(ms: number): string {
  const d = new Date(ms)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`
}

export function ReminderDialog({ note, onClose, onSave }: { note: Note; onClose: () => void; onSave: (ms: number | null) => void }) {
  const [value, setValue] = useState(() => toLocalInput(note.reminderTimeMillis ?? nextHour()))
  const [phrase, setPhrase] = useState('')
  const parsed = phrase.trim() ? parseSmartDate(phrase) : null
  const quick = (label: string, ms: number) => (
    <button type="button" className="chip" onClick={() => setValue(toLocalInput(ms))}>{label}</button>
  )
  const at = (days: number, h: number) => { const d = new Date(); d.setDate(d.getDate() + days); d.setHours(h, 0, 0, 0); return d.getTime() }
  return (
    <Dialog title="Schedule reminder" onClose={onClose} testId="reminder-dialog" footer={<>
      {note.reminderTimeMillis != null && <button type="button" className="btn danger" onClick={() => onSave(null)}>Clear reminder</button>}
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" onClick={() => { const ms = new Date(value).getTime(); if (!isNaN(ms)) onSave(ms) }}>Save</button>
    </>}>
      <p className="muted small" style={{ marginTop: 0 }}>Choose a quick schedule:</p>
      <div className="chips">
        {quick('Later today', at(0, Math.min(new Date().getHours() + 3, 20)))}
        {quick('Tonight', at(0, 20))}
        {quick('Tomorrow morning', at(1, 9))}
        {quick('Next week', at(7, 9))}
      </div>
      <p className="muted small">Follow up:</p>
      <div className="chips" data-testid="follow-up-chips">
        {followUpOptions().map((f) => <button key={f.id} type="button" className="chip" onClick={() => onSave(f.at)}>{f.label.replace('Follow up in ', 'In ')}</button>)}
      </div>
      <label className="field"><span>Date and time</span>
        <input className="input" type="datetime-local" value={value} onChange={(e) => setValue(e.target.value)} />
      </label>
      <label className="field"><span>Or type it, e.g. “friday at 3:30” or “in 20 minutes”</span>
        <input className="input" value={phrase} onChange={(e) => setPhrase(e.target.value)} placeholder="tomorrow 6pm" />
      </label>
      {parsed && (
        <div className="smart-date">
          <Icon name="alarm" size={18} />
          <span style={{ flex: 1 }}>{new Date(parsed.triggerAtMillis).toLocaleString()}</span>
          <button type="button" className="btn text" onClick={() => setValue(toLocalInput(parsed.triggerAtMillis))}>Use</button>
        </div>
      )}
      <p className="muted small">Web reminders show as browser notifications while MyKeep is open in a tab. Your phone reminds you anywhere.</p>
    </Dialog>
  )
}

function nextHour() {
  const d = new Date()
  d.setHours(d.getHours() + 1, 0, 0, 0)
  return d.getTime()
}

export function LocationDialog({ note, onClose, onSave }: {
  note: Note
  onClose: () => void
  onSave: (p: Pick<Note, 'locationName' | 'locationAddress' | 'locationLat' | 'locationLng' | 'locationRadiusMeters' | 'isGeofenceActive'> | null) => void
}) {
  const [name, setName] = useState(note.locationName ?? '')
  const [addr, setAddr] = useState(note.locationAddress ?? '')
  const [lat, setLat] = useState(note.locationLat?.toString() ?? '')
  const [lng, setLng] = useState(note.locationLng?.toString() ?? '')
  const [radius, setRadius] = useState(note.locationRadiusMeters || 150)
  const [notify, setNotify] = useState(note.isGeofenceActive)
  const [err, setErr] = useState('')
  const useGps = () => {
    if (!navigator.geolocation) { setErr("This browser can't share your location."); return }
    navigator.geolocation.getCurrentPosition(
      (p) => { setLat(p.coords.latitude.toFixed(6)); setLng(p.coords.longitude.toFixed(6)); setErr('') },
      (e) => setErr(e.code === 1 ? 'Location permission was denied.' : "Couldn't get your location."),
      { enableHighAccuracy: true, timeout: 15000 },
    )
  }
  const parseAddr = (v: string) => {
    const m = /^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$/.exec(v)
    if (m) { setLat(m[1]); setLng(m[2]) }
  }
  const query = lat && lng ? `${lat},${lng}` : addr || name
  return (
    <Dialog title="Location reminder" onClose={onClose} testId="location-dialog" footer={<>
      {(note.locationName || note.locationAddress || note.locationLat != null) && <button type="button" className="btn danger" onClick={() => onSave(null)}>Remove</button>}
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" onClick={() => onSave({
        locationName: name.trim() || null, locationAddress: addr.trim() || null,
        locationLat: lat ? Number(lat) : null, locationLng: lng ? Number(lng) : null,
        locationRadiusMeters: radius, isGeofenceActive: notify && !!lat && !!lng,
      })}>Save location</button>
    </>}>
      <label className="field"><span>Place label (e.g. Trader Joe's)</span><input className="input" value={name} onChange={(e) => setName(e.target.value)} /></label>
      <label className="field"><span>Street address or GPS (lat, lng)</span><input className="input" value={addr} onChange={(e) => { setAddr(e.target.value); parseAddr(e.target.value) }} /></label>
      <div className="row">
        <label className="field" style={{ flex: 1, minWidth: 120 }}><span>Latitude</span><input className="input" inputMode="decimal" value={lat} onChange={(e) => setLat(e.target.value)} /></label>
        <label className="field" style={{ flex: 1, minWidth: 120 }}><span>Longitude</span><input className="input" inputMode="decimal" value={lng} onChange={(e) => setLng(e.target.value)} /></label>
      </div>
      <div className="row">
        <button type="button" className="btn tonal" onClick={useGps}><Icon name="place" size={18} /><span>Use my location</span></button>
        {query && <a className="btn" href={`https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(query)}`} target="_blank" rel="noopener noreferrer">Google Maps</a>}
      </div>
      <label className="field"><span>Radius: {radius} m</span><input type="range" min={50} max={1000} step={25} value={radius} onChange={(e) => setRadius(Number(e.target.value))} /></label>
      <label className="row"><input type="checkbox" checked={notify} onChange={(e) => setNotify(e.target.checked)} /> <span>Notify on arrival</span></label>
      <p className="muted small">In a browser, arrival alerts only work while MyKeep is open in a tab.</p>
      {err && <p className="error-text">{err}</p>}
    </Dialog>
  )
}

export function RecurrenceDialog({ note, onClose }: { note: Note; onClose: () => void }) {
  const cur = parseRecurrence(note.recurrenceRule)
  const [kind, setKind] = useState<Recurrence['kind'] | 'NONE'>(cur?.kind ?? 'NONE')
  const [dow, setDow] = useState(cur?.kind === 'WEEKLY' ? cur.dayOfWeek : new Date().getDay() + 1)
  const [dom, setDom] = useState(cur?.kind === 'MONTHLY' ? cur.dayOfMonth : new Date().getDate())
  const r: Recurrence | null = kind === 'NONE' ? null : kind === 'DAILY' ? { kind } : kind === 'WEEKLY' ? { kind, dayOfWeek: dow } : { kind, dayOfMonth: dom }
  return (
    <Dialog title="Repeat: reset ticks" onClose={onClose} footer={<>
      {cur && <button type="button" className="btn" onClick={() => { store.resetRecurringNow(note.id); onClose() }}>Reset now</button>}
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" onClick={() => { store.setRecurrence(note.id, r); onClose() }}>Save</button>
    </>}>
      <p className="muted" style={{ marginTop: 0 }}>Untick every item at midnight on a schedule, for packing lists and chores.</p>
      <div className="chips">
        {(['NONE', 'DAILY', 'WEEKLY', 'MONTHLY'] as const).map((k) => (
          <button key={k} type="button" className={`chip${kind === k ? ' selected' : ''}`} onClick={() => setKind(k)}>
            {k === 'NONE' ? 'Off' : k[0] + k.slice(1).toLowerCase()}
          </button>
        ))}
      </div>
      {kind === 'WEEKLY' && (
        <label className="field"><span>Day</span>
          <select className="input" value={dow} onChange={(e) => setDow(Number(e.target.value))}>
            {DAY_NAMES.map((d, i) => <option key={d} value={i + 1}>{d}</option>)}
          </select>
        </label>
      )}
      {kind === 'MONTHLY' && (
        <label className="field"><span>Day of the month</span>
          <input className="input" type="number" min={1} max={31} value={dom} onChange={(e) => setDom(Math.max(1, Math.min(31, Number(e.target.value) || 1)))} />
        </label>
      )}
      {r && <p>{describeRecurrence(r)}.</p>}
    </Dialog>
  )
}

const EXPIRY_CHOICES = [
  { key: 'none', label: 'No end date', days: 0 },
  { key: 'day', label: 'In 1 day', days: 1 },
  { key: 'week', label: 'In 1 week', days: 7 },
  { key: 'month', label: 'In 1 month', days: 30 },
] as const

/** Picks what happens when a note is done: keep it, archive it, or self-destruct (Trash after 24 h). */
export function WhenDoneDialog({ note, onClose }: { note: Note; onClose: () => void }) {
  const [choice, setChoice] = useState<whenDone.Choice>(whenDone.choiceOf(note.whenDone))
  const saved = note.expiresAt
  const [expiry, setExpiry] = useState<'saved' | (typeof EXPIRY_CHOICES)[number]['key']>(saved != null ? 'saved' : 'none')
  const expiresAt = (): number | null => {
    if (expiry === 'saved') return saved
    const days = EXPIRY_CHOICES.find((e) => e.key === expiry)!.days
    return days ? Date.now() + days * 86_400_000 : null
  }
  return (
    <Dialog title="When done" onClose={onClose} testId="when-done-dialog" footer={<>
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" data-testid="when-done-save" onClick={() => { void store.setWhenDone(note.id, choice, expiresAt()); onClose() }}>Save</button>
    </>}>
      <p className="muted" style={{ marginTop: 0 }}>Done means using Mark done, ticking the last item, or reaching the end date.</p>
      <div className="chips">
        {whenDone.CHOICES.map((c) => (
          <button key={c.value} type="button" className={`chip${choice === c.value ? ' selected' : ''}`} aria-pressed={choice === c.value}
            data-testid={`when-done-${c.value.toLowerCase().replace('_', '-')}`} onClick={() => setChoice(c.value)}>{c.label}</button>
        ))}
      </div>
      <p>{whenDone.CHOICES.find((c) => c.value === choice)!.explain}</p>
      {choice !== 'KEEP' && (
        <>
          <h3 className="small" style={{ margin: '12px 0 6px' }}>End date</h3>
          <div className="chips">
            {saved != null && (
              <button type="button" className={`chip${expiry === 'saved' ? ' selected' : ''}`} onClick={() => setExpiry('saved')}>
                {new Date(saved).toLocaleDateString(undefined, { dateStyle: 'medium' })}
              </button>
            )}
            {EXPIRY_CHOICES.map((e) => (
              <button key={e.key} type="button" className={`chip${expiry === e.key ? ' selected' : ''}`} onClick={() => setExpiry(e.key)}>{e.label}</button>
            ))}
          </div>
        </>
      )}
    </Dialog>
  )
}
