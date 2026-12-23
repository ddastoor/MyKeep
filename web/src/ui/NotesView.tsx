import { Suspense, lazy, useEffect, useMemo, useRef, useState, type TouchEvent } from 'react'
import * as store from '../store'
import { NOTE_COLORS, hasLocation, isPrivate, newNote, noteColor, uuid, type Note } from '../model'
import { DATE_RANGES, inDateRange, suggestSearchName, type DateRange, type SavedSearch } from '../domain/timeSavers'
import { noteSearchText } from '../domain/notes'
import { NoteCard } from './NoteCard'
import { Icon, type IconName } from './Icon'
import { Dialog, openNote, useMenu } from './common'
import { ColorPicker, ReminderDialog, TagPicker, flattenTags } from './pickers'
import { OnThisDayCard } from './capture'
const MergeNotesDialog = lazy(() => import('./screens').then((m) => ({ default: m.MergeNotesDialog })))
import { matchesSearch, parseSearch } from '../domain/insights'
import * as prefsStore from '../insightsStore'
import { isPinnedInTag } from '../domain/editing'
import { noteSyncState } from '../domain/reliability'
import * as drive from '../sync/drive'

export type ViewMode = 'notes' | 'reminders' | 'archive' | 'trash' | 'tag' | 'vault'

type Filter = 'all' | 'checklists' | 'reminders' | 'locations' | 'images' | 'drawings' | 'voice' | 'locked' | 'links' | 'files'
const FILTERS: { id: Filter; label: string }[] = [
  { id: 'all', label: 'All' }, { id: 'checklists', label: 'Checklists' }, { id: 'reminders', label: 'Reminders' },
  { id: 'locations', label: 'Locations' }, { id: 'images', label: 'Images' }, { id: 'drawings', label: 'Drawings' },
  { id: 'voice', label: 'Voice' }, { id: 'links', label: 'Links' }, { id: 'files', label: 'Files' }, { id: 'locked', label: 'Locked' },
]

function matches(n: Note, f: Filter): boolean {
  switch (f) {
    case 'all': return true
    case 'checklists': return n.noteType === 'CHECKLIST' || /^\s*[-*+]\s+\[[ xX]]/m.test(n.body)
    case 'reminders': return n.reminderTimeMillis != null
    case 'locations': return hasLocation(n)
    case 'images': return n.attachments.some((a) => a.type === 'IMAGE')
    case 'drawings': return n.attachments.some((a) => a.type === 'DRAWING')
    case 'voice': return n.attachments.some((a) => a.type === 'VOICE')
    case 'links': return n.attachments.some((a) => a.type === 'LINK_PREVIEW')
    case 'files': return n.attachments.some((a) => a.type === 'DOCUMENT')
    case 'locked': return isPrivate(n)
  }
}

export function NotesView({ mode, tagId, query, dark, onQuery, initialColor }: { mode: ViewMode; tagId?: string; query: string; dark: boolean; onQuery?: (q: string) => void; initialColor?: string | null }) {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [filter, setFilter] = useState<Filter>('all')
  const [color, setColor] = useState<string | null>(initialColor ?? null)
  useEffect(() => {
    if (initialColor !== undefined) setColor(initialColor)
  }, [initialColor])
  const [date, setDate] = useState<DateRange>('any')
  const [tagFilter, setTagFilter] = useState<string | null>(null)
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [pickMode, setPickMode] = useState(false)
  const [pullDist, setPullDist] = useState(0)
  const pullDistRef = useRef(0)
  const pullStartY = useRef<number | null>(null)
  const [dialog, setDialog] = useState<'color' | 'tags' | 'empty' | 'merge' | 'reminder' | 'save-search' | null>(null)
  useEffect(() => { setPickMode(false) }, [mode])
  const [searchName, setSearchName] = useState('')
  const menu = useMenu()
  const scopeTag = tagId ?? tagFilter
  const tagScope = useMemo(() => (scopeTag ? store.descendantIds(scopeTag, s.tags) : null), [scopeTag, s.tags])
  const saved = s.settings.savedSearches ?? []
  const current: Omit<SavedSearch, 'id' | 'name'> = { query: query.trim(), type: filter, color, tagId: tagFilter, date }
  const filtersOn = !!(current.query || filter !== 'all' || color || tagFilter || date !== 'any')
  const isActive = (x: SavedSearch) => x.query === current.query && x.type === filter && x.color === color && x.tagId === tagFilter && x.date === date
  const applySaved = (x: SavedSearch) => {
    setFilter(FILTERS.some((f) => f.id === x.type) ? x.type as Filter : 'all')
    setColor(x.color); setDate(x.date)
    setTagFilter(x.tagId && s.tags.some((t) => t.id === x.tagId) ? x.tagId : null)
    onQuery?.(x.query)
  }
  const clearFilters = () => { setFilter('all'); setColor(null); setDate('any'); setTagFilter(null); onQuery?.('') }

  const prefs = prefsStore.usePrefs()
  const custom = prefs.sortMode === 'custom' && mode !== 'reminders' && mode !== 'trash'
  const [dragId, setDragId] = useState<string | null>(null)
  const [dropId, setDropId] = useState<string | null>(null)
  const visible = useMemo(() => {
    const parsed = parseSearch(query)
    // in:all searches Archive and Trash as well (from the Notes view).
    const everywhere = parsed.everywhere && (mode === 'notes' || mode === 'tag')
    return notes.filter((n) => {
      if (everywhere) { /* every section */ }
      else if (mode === 'trash') { if (!n.isTrashed) return false }
      else if (n.isTrashed) return false
      if (!everywhere && mode === 'archive' && !n.isArchived) return false
      if (!everywhere && (mode === 'notes' || mode === 'reminders') && n.isArchived) return false
      if (mode === 'reminders' && n.reminderTimeMillis == null && !hasLocation(n)) return false
      if (mode === 'vault' && !n.isLocked) return false
      if (tagScope && !n.tagIds.some((t) => tagScope.has(t))) return false
      if (!matches(n, filter)) return false
      if (!inDateRange(n, date)) return false
      if (color && noteColor(n.colorKey).key !== color) return false
      if (!matchesSearch(n, parsed, noteSearchText(n))) return false
      return true
    }).sort((a, b) => (mode === 'reminders' ? (a.reminderTimeMillis ?? Infinity) - (b.reminderTimeMillis ?? Infinity)
      : custom ? (a.manualOrder ?? 0) - (b.manualOrder ?? 0) || b.updatedAt - a.updatedAt : b.updatedAt - a.updatedAt))
  }, [notes, mode, filter, color, query, tagScope, date, custom])

  // A tag view has its own pinned notes (pinned in that tag); everywhere else uses the main pin.
  const pinned = mode === 'tag' && tagId ? visible.filter((n) => isPinnedInTag(n, tagId)) : mode === 'notes' ? visible.filter((n) => n.isPinned) : []
  const others = visible.filter((n) => !pinned.includes(n))
  const selecting = selected.size > 0 || pickMode
  const toggleSelect = (n: Note) => setSelected((prev) => { const x = new Set(prev); if (x.has(n.id)) x.delete(n.id); else x.add(n.id); return x })
  const ids = [...selected]
  const clear = () => { setSelected(new Set()); setPickMode(false) }
  const openFor = (n: Note) => openNote(n.id)
  const storedById = new Map(s.stored.map((n) => [n.id, n]))
  const group = (n: Note) => (pinned.includes(n) ? pinned : others)
  const dragFor = (n: Note) => (custom && !selecting && !isPrivate(n) ? {
    draggable: true,
    ...(dropId === n.id && dragId !== n.id ? { className: 'card drop-before' } : {}),
    onDragStart: (e: React.DragEvent) => { setDragId(n.id); e.dataTransfer.effectAllowed = 'move' },
    onDragOver: (e: React.DragEvent) => { if (dragId && group(n).some((x) => x.id === dragId)) { e.preventDefault(); setDropId(n.id) } },
    onDragEnd: () => { setDragId(null); setDropId(null) },
    onDrop: (e: React.DragEvent) => { e.preventDefault(); if (dragId && dragId !== n.id) void prefsStore.moveInCustomOrder(group(n), dragId, n.id); setDragId(null); setDropId(null) },
  } : undefined)
  const connected = !!s.account.email || drive.hasValidToken()
  const card = (n: Note) => (
    <NoteCard key={n.id} note={n} open={store.isOpen(storedById.get(n.id)!, s)} tags={s.tags} dark={dark}
      selected={selected.has(n.id)} selecting={selecting} onOpen={openFor} onToggleSelect={toggleSelect}
      titleOnly={s.settings.hidePreviews} syncState={noteSyncState(n, { connected, failed: s.sync.kind === 'error' })}
      pinnedHere={mode === 'tag' && !!tagId && isPinnedInTag(n, tagId)} drag={dragFor(n)} />
  )
  const moveSelected = async (delta: number) => {
    const id = ids[0]
    const list = group(visible.find((n) => n.id === id)!)
    const i = list.findIndex((n) => n.id === id)
    const j = i + delta
    if (j < 0 || j >= list.length) return
    await prefsStore.moveInCustomOrder(list, id, delta < 0 ? list[j].id : list[j + 1]?.id ?? null)
  }
  const allPinned = mode === 'tag' && tagId
    ? ids.length > 0 && ids.every((id) => { const n = storedById.get(id); return !!n && isPinnedInTag(n, tagId) })
    : ids.length > 0 && ids.every((id) => storedById.get(id)?.isPinned)
  const pinSelected = async () => {
    if (mode === 'tag' && tagId) { for (const id of ids) { const n = storedById.get(id); if (n && isPinnedInTag(n, tagId) === allPinned) await store.togglePinnedInTag(id, tagId) } }
    else await store.setFlags(ids, { isPinned: !allPinned })
  }

  // List shortcuts (Google Keep's): j/k move between notes, x selects, e archives, f pins,
  // # moves to Trash; each acts on the selection, or on the focused note when nothing is selected.
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement
      if (e.ctrlKey || e.metaKey || e.altKey || t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable) return
      if (document.querySelector('.dialog-wrap, .menu, [data-testid="note-editor"]')) return
      const cards = [...document.querySelectorAll<HTMLElement>('[data-testid="note-card"]')]
      const focused = (document.activeElement as HTMLElement | null)?.closest<HTMLElement>('[data-testid="note-card"]') ?? null
      const targets = selected.size ? [...selected] : focused?.dataset.noteId ? [focused.dataset.noteId] : []
      if (e.key === 'j' || e.key === 'k') {
        if (!cards.length) return
        e.preventDefault()
        const i = focused ? cards.indexOf(focused) : -1
        const next = cards[Math.max(0, Math.min(cards.length - 1, i < 0 ? 0 : i + (e.key === 'j' ? 1 : -1)))]
        next.focus()
        next.scrollIntoView({ block: 'nearest' })
      } else if (e.key === 'x' && focused?.dataset.noteId) {
        e.preventDefault()
        const n = storedById.get(focused.dataset.noteId)
        if (n) toggleSelect(n)
      } else if (e.key === 'Escape' && selected.size) {
        e.preventDefault(); clear()
      } else if (!targets.length || mode === 'trash') {
        return
      } else if (e.key === 'e') {
        e.preventDefault(); void store.archiveNotes(targets, mode !== 'archive'); clear()
      } else if (e.key === 'f') {
        e.preventDefault()
        if (mode === 'tag' && tagId) { for (const id of targets) void store.togglePinnedInTag(id, tagId) }
        else void store.setFlags(targets, { isPinned: !targets.every((id) => storedById.get(id)?.isPinned) })
        clear()
      } else if (e.key === '#') {
        e.preventDefault(); void store.trashNotes(targets); clear()
      }
    }
    window.addEventListener('keydown', k)
    return () => window.removeEventListener('keydown', k)
  })

  const pullEnabled = !selecting && !dragId && (mode === 'notes' || mode === 'reminders' || mode === 'archive' || mode === 'tag')
  const PULL_THRESHOLD = 56
  const atScrollTop = () => {
    const main = document.querySelector<HTMLElement>('.main')
    const content = document.querySelector<HTMLElement>('.content')
    const docScroll = document.scrollingElement?.scrollTop ?? 0
    return (main ? main.scrollTop : 0) <= 1 && (content ? content.scrollTop : 0) <= 1 && docScroll <= 1 && window.scrollY <= 1
  }
  const onTouchStart = (e: TouchEvent<HTMLDivElement>) => {
    if (!pullEnabled || e.touches.length !== 1 || !atScrollTop()) { pullStartY.current = null; return }
    pullStartY.current = e.touches[0].clientY
  }
  const onTouchMove = (e: TouchEvent<HTMLDivElement>) => {
    if (pullStartY.current == null || !pullEnabled || e.touches.length !== 1) return
    const dy = e.touches[0].clientY - pullStartY.current
    if (dy <= 0 || !atScrollTop()) { pullDistRef.current = 0; setPullDist(0); return }
    const dist = Math.min(76, Math.round(dy * 0.55))
    pullDistRef.current = dist
    setPullDist(dist)
  }
  const onTouchEnd = () => {
    if (pullStartY.current == null) return
    pullStartY.current = null
    const triggered = pullDistRef.current >= PULL_THRESHOLD
    pullDistRef.current = 0
    setPullDist(0)
    if (!triggered) return
    void drive.triggerManualSync({ onOpenSync: () => { location.hash = '#/sync' } })
  }

  // Also allow starting a downward pull-to-sync gesture from the sticky top header/search bar.
  useEffect(() => {
    if (!pullEnabled) return
    const bar = document.querySelector<HTMLElement>('.topbar')
    if (!bar) return
    const handleStart = (e: globalThis.TouchEvent) => {
      if (e.touches.length !== 1 || !atScrollTop()) { pullStartY.current = null; return }
      pullStartY.current = e.touches[0].clientY
    }
    const handleMove = (e: globalThis.TouchEvent) => {
      if (pullStartY.current == null || e.touches.length !== 1) return
      const dy = e.touches[0].clientY - pullStartY.current
      if (dy <= 0 || !atScrollTop()) { pullDistRef.current = 0; setPullDist(0); return }
      const dist = Math.min(76, Math.round(dy * 0.55))
      pullDistRef.current = dist
      setPullDist(dist)
    }
    const handleEnd = () => {
      if (pullStartY.current == null) return
      pullStartY.current = null
      const triggered = pullDistRef.current >= PULL_THRESHOLD
      pullDistRef.current = 0
      setPullDist(0)
      if (!triggered) return
      void drive.triggerManualSync({ onOpenSync: () => { location.hash = '#/sync' } })
    }
    const handleCancel = () => { pullStartY.current = null; pullDistRef.current = 0; setPullDist(0) }
    bar.addEventListener('touchstart', handleStart, { passive: true })
    bar.addEventListener('touchmove', handleMove, { passive: true })
    bar.addEventListener('touchend', handleEnd, { passive: true })
    bar.addEventListener('touchcancel', handleCancel, { passive: true })
    return () => {
      bar.removeEventListener('touchstart', handleStart)
      bar.removeEventListener('touchmove', handleMove)
      bar.removeEventListener('touchend', handleEnd)
      bar.removeEventListener('touchcancel', handleCancel)
    }
  }, [pullEnabled])

  return (
    <div
      className={selecting ? 'selecting' : ''}
      onTouchStart={onTouchStart}
      onTouchMove={onTouchMove}
      onTouchEnd={onTouchEnd}
      onTouchCancel={() => { pullStartY.current = null; pullDistRef.current = 0; setPullDist(0) }}
    >
      {(pullDist > 12 || (pullEnabled && s.sync.kind === 'syncing')) && (
        <div
          className={`pull-sync-pill${pullDist >= PULL_THRESHOLD || s.sync.kind === 'syncing' ? ' ready' : ''}`}
          role="status"
          data-testid="pull-sync-indicator"
          style={pullDist > 12 ? { transform: `translateY(${Math.min(10, Math.round((pullDist - 12) / 6))}px)` } : undefined}
        >
          <Icon name="sync" size={16} />
          <span>{s.sync.kind === 'syncing' ? 'Syncing…' : pullDist >= PULL_THRESHOLD ? 'Release to sync' : 'Pull down to sync'}</span>
        </div>
      )}
      {mode === 'notes' && !query && !selecting && <OnThisDayCard />}
      {selecting && (
        <div className="selbar" data-testid="selection-bar">
          <button type="button" className="icon-btn" aria-label="Cancel selection" onClick={clear}><Icon name="close" /></button>
          <span className="count">{selected.size ? `${selected.size} selected` : 'Tap 2+ notes to merge'}</span>
          {mode === 'trash' ? (
            <>
              <button type="button" className="icon-btn" aria-label="Restore" title="Restore" disabled={!ids.length} onClick={() => { store.setFlags(ids, { isTrashed: false }); clear() }}><Icon name="restore" /></button>
              <button type="button" className="icon-btn" aria-label="Delete forever" title="Delete forever" disabled={!ids.length} onClick={() => { store.deleteForever(ids); clear() }}><Icon name="delete_forever" /></button>
            </>
          ) : (
            <>
              {ids.length >= 2 && (
                <button type="button" className="btn primary sm" data-testid="selbar-merge" onClick={() => setDialog('merge')}>
                  <Icon name="merge" size={16} /><span>Merge</span>
                </button>
              )}
              <button type="button" className="icon-btn" aria-label={allPinned ? 'Unpin selected' : mode === 'tag' ? 'Pin selected in this tag' : 'Pin selected'} title={allPinned ? 'Unpin' : mode === 'tag' ? 'Pin in this tag' : 'Pin'} disabled={!ids.length} data-testid="bulk-pin"
                onClick={() => { void pinSelected(); clear() }}><Icon name={allPinned ? 'pin' : 'pin_outline'} /></button>
              <button type="button" className="icon-btn" aria-label="Color selected" title="Color" disabled={!ids.length} onClick={() => setDialog('color')}><Icon name="palette" /></button>
              <button type="button" className="icon-btn" aria-label="Tag selected" title="Tags" disabled={!ids.length} onClick={() => setDialog('tags')}><Icon name="label" /></button>
              <button type="button" className="icon-btn" aria-label={mode === 'archive' ? 'Unarchive selected' : 'Archive selected'} title="Archive" disabled={!ids.length}
                onClick={() => { store.archiveNotes(ids, mode !== 'archive'); clear() }}><Icon name={mode === 'archive' ? 'unarchive' : 'archive'} /></button>
              <button type="button" className="icon-btn" aria-label="Move selected to Trash" title="Trash" disabled={!ids.length} onClick={() => { store.trashNotes(ids); clear() }}><Icon name="delete" /></button>
              {custom && ids.length === 1 && <>
                <button type="button" className="icon-btn" aria-label="Move earlier" title="Move earlier" data-testid="move-earlier" onClick={() => void moveSelected(-1)}>↑</button>
                <button type="button" className="icon-btn" aria-label="Move later" title="Move later" data-testid="move-later" onClick={() => void moveSelected(1)}>↓</button>
              </>}
              <button type="button" className="icon-btn" aria-label="More bulk actions" onClick={(e) => menu.open(e.currentTarget, [
                { label: 'Select all', icon: 'checkbox', onClick: () => setSelected(new Set(visible.map((n) => n.id))) },
                { label: 'Set reminder…', icon: 'alarm', testId: 'bulk-reminder', onClick: () => setDialog('reminder') },
                ...(ids.some((id) => storedById.get(id)?.reminderTimeMillis != null) ? [{ label: 'Remove reminders', icon: 'alarm', onClick: () => { void store.setReminders(ids, null); clear() } }] : []),
                ids.every((id) => storedById.get(id)?.isLocked)
                  ? { label: 'Remove from vault', icon: 'lock_open', onClick: async () => { await store.setNotesLocked(ids, false); clear() } }
                  : { label: 'Move to vault', icon: 'lock', testId: 'bulk-vault', onClick: async () => { await store.setNotesLocked(ids, true); clear() } },
                { label: 'Make a copy', icon: 'copy', onClick: async () => { for (const id of ids) await store.duplicateNote(id); clear() } },
                ...(ids.length > 1 ? [{ label: 'Merge into one note', icon: 'merge', testId: 'bulk-merge', onClick: () => setDialog('merge') }] : []),
              ])}><Icon name="more" /></button>
            </>
          )}
        </div>
      )}

      <div className="chips" role="toolbar" aria-label="Filters">
        {saved.map((x) => (
          <button key={x.id} type="button" className={`chip${isActive(x) ? ' selected' : ''}`} aria-pressed={isActive(x)} data-testid="saved-search"
            title={isActive(x) ? 'Saved search (click for options)' : 'Saved search'}
            onClick={(e) => (isActive(x)
              ? menu.open(e.currentTarget, [
                { label: 'Clear filters', icon: 'close', onClick: clearFilters },
                { label: 'Delete saved search', icon: 'delete', danger: true, onClick: () => void store.updateSettings({ savedSearches: saved.filter((y) => y.id !== x.id) }) },
              ])
              : applySaved(x))}
            onContextMenu={(e) => { e.preventDefault(); menu.open(e.currentTarget, [{ label: `Delete “${x.name}”`, icon: 'delete', danger: true, onClick: () => void store.updateSettings({ savedSearches: saved.filter((y) => y.id !== x.id) }) }]) }}>
            <Icon name="bookmark" size={16} />{x.name}
          </button>
        ))}
        {FILTERS.map((f) => (
          <button key={f.id} type="button" className={`chip${filter === f.id ? ' selected' : ''}`} aria-pressed={filter === f.id} onClick={() => setFilter(f.id)}>
            {filter === f.id && f.id !== 'all' && <Icon name="check" size={16} />}{f.label}
          </button>
        ))}
        {mode !== 'reminders' && mode !== 'trash' && (
          <button type="button" className={`chip${custom ? ' selected' : ''}`} data-testid="sort-chip" onClick={(e) => menu.open(e.currentTarget, [
            { label: 'Sort by last edited', onClick: () => void prefsStore.updatePrefs({ sortMode: 'edited' }) },
            { label: 'Custom order (drag notes, or select one and use the arrows)', testId: 'sort-custom', onClick: () => void prefsStore.updatePrefs({ sortMode: 'custom' }) },
          ])}>
            <Icon name="sort" size={16} />{custom ? 'Custom order' : 'Last edited'}
          </button>
        )}
        {mode !== 'trash' && visible.length >= 2 && (
          <button
            type="button"
            className={`chip${pickMode ? ' selected' : ''}`}
            aria-pressed={pickMode}
            data-testid="home-select-merge"
            onClick={() => { if (pickMode) clear(); else setPickMode(true) }}
          >
            <Icon name="merge" size={16} />Select to merge
          </button>
        )}
        <button type="button" className={`chip${color ? ' selected' : ''}`} data-testid="color-filter" onClick={(e) => menu.open(e.currentTarget, [
          { label: 'Any color', onClick: () => setColor(null) },
          ...NOTE_COLORS.map((c) => ({ label: c.name, onClick: () => setColor(c.key) })),
        ])}>
          <Icon name="palette" size={16} />{color ? noteColor(color).name : 'Colors'}
        </button>
        {!tagId && s.tags.length > 0 && (
          <button type="button" className={`chip${tagFilter ? ' selected' : ''}`} data-testid="tag-filter" onClick={(e) => menu.open(e.currentTarget, [
            { label: 'Any tag', onClick: () => setTagFilter(null) },
            ...flattenTags(s.tags).map(({ tag, depth }) => ({ label: `${'  '.repeat(depth)}${tag.name}`, icon: 'label', onClick: () => setTagFilter(tag.id) })),
          ])}>
            <Icon name="label" size={16} />{tagFilter ? (s.tags.find((t) => t.id === tagFilter)?.name ?? 'Tag') : 'Tags'}
          </button>
        )}
        <button type="button" className={`chip${date !== 'any' ? ' selected' : ''}`} data-testid="date-filter" onClick={(e) => menu.open(e.currentTarget,
          DATE_RANGES.map((r) => ({ label: r.id === 'any' ? 'Any time' : `Created ${r.label.toLowerCase()}`, onClick: () => setDate(r.id) })))}>
          <Icon name="event" size={16} />{date === 'any' ? 'Date' : DATE_RANGES.find((r) => r.id === date)!.label}
        </button>
        {filtersOn && !saved.some(isActive) && (
          <button type="button" className="chip" data-testid="save-search" title="Save this search" onClick={() => {
            setSearchName(suggestSearchName(current, FILTERS.find((f) => f.id === filter)!.label, color ? noteColor(color).name : null, tagFilter ? s.tags.find((t) => t.id === tagFilter)?.name ?? null : null))
            setDialog('save-search')
          }}>
            <Icon name="bookmark_add" size={16} />Save search
          </button>
        )}
      </div>

      {mode === 'trash' && (
        <div className="row" style={{ justifyContent: 'space-between', margin: '4px 4px 12px' }}>
          <span className="muted small">Notes in Trash are deleted after 7 days.</span>
          {visible.length > 0 && <button type="button" className="btn danger" onClick={() => setDialog('empty')}>Empty Trash</button>}
        </div>
      )}

      {visible.length === 0 ? (
        <div className="empty" data-testid="empty-state">
          {(() => {
            const c = emptyCopy(mode, filtersOn)
            return <>
              {c.icon ? <span className="empty-icon" aria-hidden="true"><Icon name={c.icon} size={36} /></span> : <img src={`${import.meta.env.BASE_URL}empty-notes.jpg`} alt="" />}
              <h2>{c.title}</h2>
              <p>{c.body}</p>
            </>
          })()}
          {mode === 'notes' && !filtersOn && s.stored.length === 0 && (
            <a className="btn" href="#/import" data-testid="empty-import-keep"><Icon name="upload" size={18} /><span>Import from Google Keep</span></a>
          )}
        </div>
      ) : (
        <>
          {pinned.length > 0 && <div className="section-label" data-testid="pinned-label">{mode === 'tag' ? `Pinned in ${tagId ? s.tags.find((t) => t.id === tagId)?.name ?? 'this tag' : 'this tag'}` : 'Pinned'}</div>}
          {pinned.length > 0 && <div className={`grid${s.settings.layout === 'list' ? ' list' : ''}`}>{pinned.map(card)}</div>}
          {pinned.length > 0 && others.length > 0 && <div className="section-label">Others</div>}
          <div className={`grid${s.settings.layout === 'list' ? ' list' : ''}`} data-testid="note-grid">{others.map(card)}</div>
        </>
      )}

      {dialog === 'reminder' && (
        <ReminderDialog note={newNote({ reminderTimeMillis: null })} onClose={() => setDialog(null)}
          onSave={(ms) => { void store.setReminders(ids, ms); setDialog(null); clear() }} />
      )}
      {dialog === 'save-search' && (
        <Dialog title="Save this search" onClose={() => setDialog(null)} testId="save-search-dialog" footer={<>
          <button type="button" className="btn text" onClick={() => setDialog(null)}>Cancel</button>
          <button type="button" className="btn primary" data-testid="save-search-ok" disabled={!searchName.trim()} onClick={() => {
            void store.updateSettings({ savedSearches: [...saved, { id: uuid(), name: searchName.trim().slice(0, 60), ...current }] })
            setDialog(null)
            store.toast('Search saved. It appears first in the filter bar.')
          }}>Save</button>
        </>}>
          <label className="field"><span>Name</span>
            <input className="input" autoFocus value={searchName} maxLength={60} onChange={(e) => setSearchName(e.target.value)} placeholder="Receipts this month" />
          </label>
        </Dialog>
      )}
      {dialog === 'color' && (
        <Dialog title="Note color" onClose={() => setDialog(null)}>
          <ColorPicker value={null} dark={dark} onPick={(k) => { store.setFlags(ids, { colorKey: k }); setDialog(null); clear() }} />
        </Dialog>
      )}
      {dialog === 'merge' && <Suspense fallback={null}><MergeNotesDialog noteIds={ids} defaultTitle={visible.find((n) => ids.includes(n.id) && n.title.trim())?.title ?? 'Merged note'}
        onClose={() => setDialog(null)} onMerged={(id) => { clear(); openNote(id) }} /></Suspense>}
      {dialog === 'tags' && (
        <Dialog title="Tags" onClose={() => { setDialog(null); clear() }}>
          <TagPicker noteIds={ids} />
        </Dialog>
      )}
      {dialog === 'empty' && (
        <Dialog title="Empty Trash?" onClose={() => setDialog(null)} footer={<>
          <button type="button" className="btn text" onClick={() => setDialog(null)}>Cancel</button>
          <button type="button" className="btn primary" onClick={() => { store.emptyTrash(); setDialog(null) }}>Empty Trash</button>
        </>}>
          <p>All notes in Trash will be permanently deleted, here and on your other devices after the next sync.</p>
        </Dialog>
      )}
      {menu.node}
    </div>
  )
}

/** What an empty list says. Kept word for word with Android (HomeScreen.kt, emptyStateCopy). */
function emptyCopy(mode: string, filtersOn: boolean): { icon: IconName | null; title: string; body: string } {
  if (filtersOn) return { icon: 'search', title: 'No matching notes', body: 'Try other words, or clear the filters.' }
  if (mode === 'archive') return { icon: 'archive', title: 'Nothing archived', body: 'Archive notes you want to keep but not see every day. They stay searchable.' }
  if (mode === 'trash') return { icon: 'delete', title: 'Trash is empty', body: 'Notes you delete wait here for a while, so a slip is never final.' }
  if (mode === 'reminders') return { icon: 'alarm', title: 'No reminders yet', body: 'Add a time or a place to any note and MyKeep will remind you.' }
  if (mode === 'vault') return { icon: 'lock', title: 'The vault is empty', body: 'Lock a note from its menu and it is kept here, encrypted.' }
  if (mode === 'tag') return { icon: 'label', title: 'No notes with this tag', body: 'Add the tag to a note from its tag button.' }
  return { icon: null, title: 'Your notebook is quiet', body: 'Take a note, a checklist, a sketch or a voice note.' }
}
