// Screens and dialogs for features 33–50: find and replace (in a note and across notes), the
// table editor, the note outline, the sync conflict view, per-note sync dots, recent notes and
// the activity log.
import { useEffect, useMemo, useState } from 'react'
import * as store from '../store'
import * as drive from '../sync/drive'
import { isPrivate, type Note } from '../model'
import { countInNote, findMatches, outline, recentNotes, type FindOptions, type OutlineEntry } from '../domain/editing'
import { SYNC_STATE_LABEL, comparableText, noteSyncState, parseConflict, sideBySide, type NoteSyncState, type Resolution } from '../domain/reliability'
import { Icon } from './Icon'
import { Dialog, formatWhen, openNote } from './common'
import { NoteCard } from './NoteCard'

// ---------------- Find and replace in a note ----------------
export function FindReplaceBar({ text, matchCount, editable, onReplaceAll, onReplaceOne, onFocusMatch, onStateChange, onClose }: {
  /** Everything searched: title, text and list items joined (used when matchCount is not supplied). */
  text: string
  /** Optional exact match count aligned with rendered Markdown / Rich Text highlights. */
  matchCount?: number
  editable: boolean
  onReplaceAll: (find: string, replace: string, opts: FindOptions) => void
  onReplaceOne: (find: string, replace: string, opts: FindOptions, index: number) => void
  onFocusMatch: (find: string, opts: FindOptions, index: number) => void
  onStateChange?: (state: { query: string; opts: FindOptions; index: number }) => void
  onClose: () => void
}) {
  const [find, setFind] = useState('')
  const [replace, setReplace] = useState('')
  const [opts, setOpts] = useState<FindOptions>({})
  const [index, setIndex] = useState(0)
  const fallbackCount = useMemo(() => findMatches(text, find, opts).length, [text, find, opts])
  const count = matchCount !== undefined ? matchCount : fallbackCount
  const at = count ? Math.min(index, count - 1) : 0
  useEffect(() => {
    onStateChange?.({ query: find, opts, index: at })
  }, [find, opts, at]) // eslint-disable-line react-hooks/exhaustive-deps
  const move = (d: number) => {
    if (!count) return
    const next = (at + d + count) % count
    setIndex(next)
    onFocusMatch(find, opts, next)
  }
  return (
    <div className="find-bar" role="search" aria-label="Find and replace" data-testid="find-bar">
      <input className="input" autoFocus placeholder="Find in note" aria-label="Find" value={find} data-testid="find-input"
        onChange={(e) => { const v = e.target.value; setFind(v); setIndex(0); if (v) onFocusMatch(v, opts, 0) }}
        onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); move(e.shiftKey ? -1 : 1) } else if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); onClose() } }} />
      <span className="count" data-testid="find-count" aria-live="polite">{find ? (count ? `${at + 1} of ${count}` : 'No matches') : ''}</span>
      <button type="button" className="icon-btn sm" aria-label="Previous match" data-testid="find-prev" disabled={!count} onClick={() => move(-1)}><span style={{ display: 'inline-flex', transform: 'rotate(180deg)' }}><Icon name="chevron_right" size={18} /></span></button>
      <button type="button" className="icon-btn sm" aria-label="Next match" data-testid="find-next" disabled={!count} onClick={() => move(1)}><Icon name="chevron_right" size={18} /></button>
      <label className="opt"><input type="checkbox" checked={!!opts.caseSensitive} data-testid="find-case" onChange={(e) => { const next = { ...opts, caseSensitive: e.target.checked }; setOpts(next); setIndex(0) }} />Aa</label>
      <label className="opt"><input type="checkbox" checked={!!opts.wholeWord} data-testid="find-word" onChange={(e) => { const next = { ...opts, wholeWord: e.target.checked }; setOpts(next); setIndex(0) }} />Whole word</label>
      <button type="button" className="icon-btn sm" aria-label="Close find" data-testid="find-close" onClick={onClose}><Icon name="close" size={18} /></button>
      {editable && (
        <div className="row" style={{ flexBasis: '100%', gap: 6 }}>
          <input className="input" placeholder="Replace with" aria-label="Replace with" value={replace} data-testid="replace-input" onChange={(e) => setReplace(e.target.value)} />
          <button type="button" className="btn text" disabled={!count} data-testid="replace-one" onClick={() => onReplaceOne(find, replace, opts, at)}>Replace</button>
          <button type="button" className="btn text" disabled={!count} data-testid="replace-all" onClick={() => onReplaceAll(find, replace, opts)}>Replace all</button>
        </div>
      )}
      {!editable && find && <span className="muted small" style={{ flexBasis: '100%' }} data-testid="find-readonly-hint">Switch to EDIT to replace.</span>}
    </div>
  )
}

// ---------------- Find and replace across notes ----------------
export function ReplaceAcrossScreen({ dark }: { dark: boolean }) {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [find, setFind] = useState('')
  const [replace, setReplace] = useState('')
  const [opts, setOpts] = useState<FindOptions>({})
  const [includeArchived, setIncludeArchived] = useState(true)
  const [confirm, setConfirm] = useState(false)
  const storedById = new Map(s.stored.map((n) => [n.id, n]))
  const hits = useMemo(() => {
    if (!find) return []
    return notes.filter((n) => !n.isTrashed && (includeArchived || !n.isArchived) && store.isOpen(storedById.get(n.id)!, s))
      .map((n) => ({ note: n, count: countInNote(n, find, opts) })).filter((h) => h.count > 0)
      .sort((a, b) => b.note.updatedAt - a.note.updatedAt)
  }, [notes, find, opts, includeArchived]) // eslint-disable-line react-hooks/exhaustive-deps
  const total = hits.reduce((x, h) => x + h.count, 0)
  const locked = notes.filter((n) => !n.isTrashed && isPrivate(n) && !store.isOpen(storedById.get(n.id)!, s)).length
  return (
    <div className="screen" data-testid="replace-screen">
      <h1 className="page-title">Find and replace</h1>
      <p className="muted">Search every note's title, text and list items, then replace the words in all of them at once. Each changed note keeps a version you can restore, and Undo puts everything back.</p>
      <div className="row" style={{ gap: 8, flexWrap: 'wrap', margin: '12px 0' }}>
        <input className="input" style={{ flex: '1 1 200px' }} placeholder="Find" aria-label="Find in all notes" value={find} data-testid="replace-all-find" autoFocus onChange={(e) => setFind(e.target.value)} />
        <input className="input" style={{ flex: '1 1 200px' }} placeholder="Replace with" aria-label="Replace with" value={replace} data-testid="replace-all-with" onChange={(e) => setReplace(e.target.value)} />
        <button type="button" className="btn primary" disabled={!hits.length} data-testid="replace-all-go" onClick={() => setConfirm(true)}>Replace in {hits.length} note{hits.length === 1 ? '' : 's'}</button>
      </div>
      <div className="row" style={{ gap: 16, flexWrap: 'wrap' }}>
        <label className="row"><input type="checkbox" checked={!!opts.caseSensitive} onChange={(e) => setOpts({ ...opts, caseSensitive: e.target.checked })} /> <span>Match case</span></label>
        <label className="row"><input type="checkbox" checked={!!opts.wholeWord} onChange={(e) => setOpts({ ...opts, wholeWord: e.target.checked })} /> <span>Whole words</span></label>
        <label className="row"><input type="checkbox" checked={includeArchived} onChange={(e) => setIncludeArchived(e.target.checked)} /> <span>Include archived notes</span></label>
      </div>
      {find && <p className="muted small" data-testid="replace-all-summary">{total} match{total === 1 ? '' : 'es'} in {hits.length} note{hits.length === 1 ? '' : 's'}{locked ? `. ${locked} locked note${locked === 1 ? ' is' : 's are'} skipped until unlocked.` : '.'}</p>}
      <div className={`grid${s.settings.layout === 'list' ? ' list' : ''}`}>
        {hits.map(({ note }) => (
          <NoteCard key={note.id} note={note} open tags={s.tags} dark={dark} selected={false} selecting={false} onOpen={(n) => openNote(n.id)} onToggleSelect={() => undefined} />
        ))}
      </div>
      {confirm && (
        <Dialog title="Replace in all these notes?" onClose={() => setConfirm(false)} footer={<>
          <button type="button" className="btn text" onClick={() => setConfirm(false)}>Cancel</button>
          <button type="button" className="btn primary" data-testid="replace-all-confirm" onClick={async () => {
            setConfirm(false)
            await store.replaceAcrossNotes(hits.map((h) => h.note.id), find, replace, opts)
          }}>Replace {total}</button>
        </>}>
          <p>“{find}” becomes “{replace}” {total} time{total === 1 ? '' : 's'}, in {hits.length} note{hits.length === 1 ? '' : 's'}.</p>
        </Dialog>
      )}
    </div>
  )
}

// ---------------- Table editor ----------------
export function TableDialog({ initial, onSave, onDelete, onClose }: {
  initial: string[][]
  onSave: (rows: string[][]) => void
  onDelete?: () => void
  onClose: () => void
}) {
  const [rows, setRows] = useState(initial.map((r) => [...r]))
  const cols = rows[0]?.length ?? 1
  const setCell = (r: number, c: number, v: string) => setRows(rows.map((row, i) => (i === r ? row.map((x, j) => (j === c ? v : x)) : row)))
  return (
    <Dialog title={onDelete ? 'Edit table' : 'Insert a table'} wide onClose={onClose} testId="table-dialog" footer={<>
      {onDelete && <button type="button" className="btn text danger" onClick={onDelete}>Delete table</button>}
      <span className="grow" />
      <button type="button" className="btn text" onClick={onClose}>Cancel</button>
      <button type="button" className="btn primary" data-testid="table-save" onClick={() => onSave(rows)}>{onDelete ? 'Save' : 'Insert'}</button>
    </>}>
      <div className="row" style={{ gap: 6, flexWrap: 'wrap', marginBottom: 10 }}>
        <button type="button" className="chip" data-testid="table-add-row" onClick={() => setRows([...rows, Array(cols).fill('')])}><Icon name="add" size={16} />Row</button>
        <button type="button" className="chip" disabled={rows.length <= 2} onClick={() => setRows(rows.slice(0, -1))}>Remove last row</button>
        <button type="button" className="chip" data-testid="table-add-col" disabled={cols >= 8} onClick={() => setRows(rows.map((r, i) => [...r, i === 0 ? `Column ${cols + 1}` : '']))}><Icon name="add" size={16} />Column</button>
        <button type="button" className="chip" disabled={cols <= 1} onClick={() => setRows(rows.map((r) => r.slice(0, -1)))}>Remove last column</button>
      </div>
      <div className="table-grid" style={{ gridTemplateColumns: `repeat(${cols}, minmax(90px, 1fr))` }}>
        {rows.map((r, ri) => r.map((c, ci) => (
          <input key={`${ri}-${ci}`} className={ri === 0 ? 'head' : ''} value={c} aria-label={ri === 0 ? `Header ${ci + 1}` : `Row ${ri} column ${ci + 1}`}
            data-testid={`cell-${ri}-${ci}`} onChange={(e) => setCell(ri, ci, e.target.value)} />
        )))}
      </div>
      <p className="muted small" style={{ marginTop: 8 }}>The first row is the header. Tables are saved as Markdown, so they look the same on your phone.</p>
    </Dialog>
  )
}

// ---------------- Outline ----------------
export function OutlineDialog({ entries, onJump, onClose }: { entries: OutlineEntry[]; onJump: (e: OutlineEntry) => void; onClose: () => void }) {
  const min = Math.min(...entries.map((e) => e.level))
  return (
    <Dialog title="Outline" onClose={onClose} testId="outline-dialog">
      <nav className="outline-panel" aria-label="Headings in this note">
        {entries.map((e) => (
          <button key={e.line} type="button" style={{ paddingInlineStart: 10 + (e.level - min) * 16, fontWeight: e.level === min ? 600 : 400 }} onClick={() => { onJump(e); onClose() }}>{e.text}</button>
        ))}
      </nav>
    </Dialog>
  )
}
export { outline }

// ---------------- Sync conflicts ----------------
export function ConflictDialog({ note, onClose, onResolved }: { note: Note; onClose: () => void; onResolved: (copyId: string | null) => void }) {
  const other = parseConflict(note.conflict)
  if (!other) return null
  const rows = sideBySide(comparableText(note), comparableText(other))
  const resolve = async (how: Resolution) => { const copy = await store.resolveNoteConflict(note.id, how); onResolved(copy?.id ?? null) }
  return (
    <Dialog title="Two versions of this note" wide onClose={onClose} testId="conflict-dialog" footer={<>
      <button type="button" className="btn text" data-testid="conflict-both" onClick={() => void resolve('both')}>Keep both</button>
      <button type="button" className="btn text" data-testid="conflict-merge" onClick={() => void resolve('merge')}>Merge</button>
      <button type="button" className="btn text" data-testid="conflict-theirs" onClick={() => void resolve('theirs')}>Use {other.device}'s</button>
      <button type="button" className="btn primary" data-testid="conflict-mine" onClick={() => void resolve('mine')}>Keep this one</button>
    </>}>
      <p className="muted small">This note was changed on {note.lastEditedBy ?? 'this device'} and on {other.device} before they synced. Compare them and choose. Merge keeps the text of both and every list item once.</p>
      <div className="conflict-grid" role="table" aria-label="Both versions side by side">
        <div className="h" role="columnheader">Current ({note.lastEditedBy ?? 'this device'}, {formatWhen(note.updatedAt)})</div>
        <div className="h" role="columnheader">Other ({other.device}, {formatWhen(other.updatedAt)})</div>
        {rows.map((r, i) => (
          <div key={i} style={{ display: 'contents' }} role="row">
            <div className={`c${r.same ? '' : r.left == null ? ' gap' : ' del'}`} role="cell">{r.left ?? ''}</div>
            <div className={`c${r.same ? '' : r.right == null ? ' gap' : ' add'}`} role="cell">{r.right ?? ''}</div>
          </div>
        ))}
      </div>
    </Dialog>
  )
}

// ---------------- Sync state per note ----------------
export function useNoteSyncState(n: Note | undefined): NoteSyncState {
  const sync = store.useStore((s) => s.sync)
  const email = store.useStore((s) => s.account.email)
  if (!n) return 'off'
  return noteSyncState(n, { connected: !!email || drive.hasValidToken(), failed: sync.kind === 'error' })
}
export function SyncDot({ state, size = 16 }: { state: NoteSyncState; size?: number }) {
  if (state === 'off') return null
  const icon = state === 'synced' ? 'cloud_done' : state === 'failed' ? 'cloud_off' : 'cloud'
  return <span className={`sync-dot ${state}`} title={SYNC_STATE_LABEL[state]} aria-label={SYNC_STATE_LABEL[state]} data-testid="sync-dot" data-state={state}><Icon name={icon} size={size} /></span>
}

// ---------------- Recent notes ----------------
export function RecentScreen({ dark }: { dark: boolean }) {
  const s = store.useStore((x) => x)
  const list = recentNotes(store.displayNotes(s), 10)
  const storedById = new Map(s.stored.map((n) => [n.id, n]))
  return (
    <div data-testid="recent-screen">
      <h1 className="page-title">Recent</h1>
      <p className="muted small" style={{ margin: '0 4px 12px' }}>The last 10 notes you opened or edited.</p>
      {list.length === 0 ? <div className="empty"><h2>No recent notes yet</h2></div> : (
        <div className={`grid${s.settings.layout === 'list' ? ' list' : ''}`}>
          {list.map((n) => <NoteCard key={n.id} note={n} open={store.isOpen(storedById.get(n.id)!, s)} tags={s.tags} dark={dark} selected={false} selecting={false} onOpen={(x) => openNote(x.id)} onToggleSelect={() => undefined} />)}
        </div>
      )}
    </div>
  )
}

// ---------------- Activity log ----------------
export function ActivityScreen() {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [device, setDevice] = useState<string | null>(null)
  const storedById = new Map(s.stored.map((n) => [n.id, n]))
  const devices = [...new Set(notes.map((n) => n.lastEditedBy).filter((d): d is string => !!d))].sort()
  const conflicts = notes.filter((n) => n.conflict && !n.isTrashed)
  const list = notes.filter((n) => !device || n.lastEditedBy === device).sort((a, b) => b.updatedAt - a.updatedAt).slice(0, 200)
  const failed = s.sync.kind === 'error'
  const connected = !!s.account.email || drive.hasValidToken()
  return (
    <div className="screen" data-testid="activity-screen">
      <h1 className="page-title">Activity</h1>
      <p className="muted">Which device last changed each note, and when. This browser is “{store.deviceName()}”.</p>
      {conflicts.length > 0 && (
        <div className="conflict-banner" data-testid="activity-conflicts">
          <Icon name="warning" size={18} />
          <span>{conflicts.length} note{conflicts.length === 1 ? ' has' : 's have'} two versions to compare:</span>
          {conflicts.map((n) => <button key={n.id} type="button" className="btn text" onClick={() => openNote(n.id)}>{n.title || 'Untitled'}</button>)}
        </div>
      )}
      <div className="chips" role="toolbar" aria-label="Filter by device">
        <button type="button" className={`chip${device == null ? ' selected' : ''}`} onClick={() => setDevice(null)}>All devices</button>
        {devices.map((d) => <button key={d} type="button" className={`chip${device === d ? ' selected' : ''}`} onClick={() => setDevice(d)}><Icon name="devices" size={16} />{d}</button>)}
      </div>
      <div role="list">
        {list.map((n) => {
          const masked = isPrivate(n) && !store.isOpen(storedById.get(n.id)!, s)
          const state = noteSyncState(n, { connected, failed })
          return (
            <button key={n.id} type="button" role="listitem" className="activity-row" style={{ width: '100%', background: 'none', border: 'none', borderBottom: '1px solid var(--outline-subtle)', textAlign: 'left', cursor: 'pointer', color: 'inherit', font: 'inherit' }}
              onClick={() => openNote(n.id)} data-testid="activity-row">
              <Icon name={n.isTrashed ? 'delete' : n.isArchived ? 'archive' : 'devices'} />
              <div className="grow" style={{ flex: 1 }}>
                <div className="title">{masked ? 'Locked note' : n.title || n.body.split('\n')[0].slice(0, 60) || 'Untitled'}</div>
                <div className="muted small">{formatWhen(n.updatedAt)} · {n.lastEditedBy ?? 'Unknown device'}{n.conflict ? ' · two versions' : ''}</div>
              </div>
              <SyncDot state={state} />
            </button>
          )
        })}
      </div>
    </div>
  )
}
