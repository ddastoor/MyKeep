import { useMemo, useState } from 'react'
import * as store from '../store'
import { NOTE_COLORS, hasLocation, isPrivate, noteColor, type Note } from '../model'
import { noteSearchText } from '../domain/notes'
import { NoteCard } from './NoteCard'
import { Icon } from './Icon'
import { askGeminiAbout } from './GeminiScreen'
import { Dialog, openNote, useMenu } from './common'
import { ColorPicker, TagPicker } from './pickers'
import { MergeNotesDialog } from './screens'

export type ViewMode = 'notes' | 'reminders' | 'archive' | 'trash' | 'tag' | 'vault'

type Filter = 'all' | 'checklists' | 'reminders' | 'locations' | 'images' | 'drawings' | 'voice' | 'locked' | 'links'
const FILTERS: { id: Filter; label: string }[] = [
  { id: 'all', label: 'All' }, { id: 'checklists', label: 'Checklists' }, { id: 'reminders', label: 'Reminders' },
  { id: 'locations', label: 'Locations' }, { id: 'images', label: 'Images' }, { id: 'drawings', label: 'Drawings' },
  { id: 'voice', label: 'Voice' }, { id: 'links', label: 'Links' }, { id: 'locked', label: 'Locked' },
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
    case 'locked': return isPrivate(n)
  }
}

export function NotesView({ mode, tagId, query, dark }: { mode: ViewMode; tagId?: string; query: string; dark: boolean }) {
  const s = store.useStore((x) => x)
  const notes = store.displayNotes(s)
  const [filter, setFilter] = useState<Filter>('all')
  const [color, setColor] = useState<string | null>(null)
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [dialog, setDialog] = useState<'color' | 'tags' | 'empty' | 'merge' | null>(null)
  const menu = useMenu()
  const tagScope = useMemo(() => (tagId ? store.descendantIds(tagId, s.tags) : null), [tagId, s.tags])

  const visible = useMemo(() => {
    const q = query.trim().toLowerCase()
    return notes.filter((n) => {
      if (mode === 'trash') { if (!n.isTrashed) return false }
      else if (n.isTrashed) return false
      if (mode === 'archive' && !n.isArchived) return false
      if ((mode === 'notes' || mode === 'reminders') && n.isArchived) return false
      if (mode === 'reminders' && n.reminderTimeMillis == null && !hasLocation(n)) return false
      if (mode === 'vault' && !n.isLocked) return false
      if (mode === 'tag' && !n.tagIds.some((t) => tagScope?.has(t))) return false
      if (!matches(n, filter)) return false
      if (color && noteColor(n.colorKey).key !== color) return false
      if (q && !noteSearchText(n).toLowerCase().includes(q)) return false
      return true
    }).sort((a, b) => (mode === 'reminders' ? (a.reminderTimeMillis ?? Infinity) - (b.reminderTimeMillis ?? Infinity) : b.updatedAt - a.updatedAt))
  }, [notes, mode, filter, color, query, tagScope])

  const pinned = mode === 'notes' || mode === 'tag' ? visible.filter((n) => n.isPinned) : []
  const others = visible.filter((n) => !pinned.includes(n))
  const selecting = selected.size > 0
  const toggleSelect = (n: Note) => setSelected((prev) => { const x = new Set(prev); if (x.has(n.id)) x.delete(n.id); else x.add(n.id); return x })
  const ids = [...selected]
  const clear = () => setSelected(new Set())
  const openFor = (n: Note) => openNote(n.id)
  const storedById = new Map(s.stored.map((n) => [n.id, n]))
  const card = (n: Note) => (
    <NoteCard key={n.id} note={n} open={store.isOpen(storedById.get(n.id)!, s)} tags={s.tags} dark={dark}
      selected={selected.has(n.id)} selecting={selecting} onOpen={openFor} onToggleSelect={toggleSelect} />
  )
  const allPinned = ids.length > 0 && ids.every((id) => storedById.get(id)?.isPinned)

  return (
    <div className={selecting ? 'selecting' : ''}>
      {selecting && (
        <div className="selbar" data-testid="selection-bar">
          <button type="button" className="icon-btn" aria-label="Cancel selection" onClick={clear}><Icon name="close" /></button>
          <span className="count">{selected.size} selected</span>
          {mode === 'trash' ? (
            <>
              <button type="button" className="icon-btn" aria-label="Restore" title="Restore" onClick={() => { store.setFlags(ids, { isTrashed: false }); clear() }}><Icon name="restore" /></button>
              <button type="button" className="icon-btn" aria-label="Delete forever" title="Delete forever" onClick={() => { store.deleteForever(ids); clear() }}><Icon name="delete_forever" /></button>
            </>
          ) : (
            <>
              <button type="button" className="icon-btn" aria-label={allPinned ? 'Unpin selected' : 'Pin selected'} title={allPinned ? 'Unpin' : 'Pin'}
                onClick={() => { store.setFlags(ids, { isPinned: !allPinned }); clear() }}><Icon name={allPinned ? 'pin' : 'pin_outline'} /></button>
              <button type="button" className="icon-btn" aria-label="Color selected" title="Color" onClick={() => setDialog('color')}><Icon name="palette" /></button>
              <button type="button" className="icon-btn" aria-label="Tag selected" title="Tags" onClick={() => setDialog('tags')}><Icon name="label" /></button>
              <button type="button" className="icon-btn" aria-label={mode === 'archive' ? 'Unarchive selected' : 'Archive selected'} title="Archive"
                onClick={() => { store.archiveNotes(ids, mode !== 'archive'); clear() }}><Icon name={mode === 'archive' ? 'unarchive' : 'archive'} /></button>
              <button type="button" className="icon-btn" aria-label="Move selected to Trash" title="Trash" onClick={() => { store.trashNotes(ids); clear() }}><Icon name="delete" /></button>
              <button type="button" className="icon-btn" aria-label="More bulk actions" onClick={(e) => menu.open(e.currentTarget, [
                { label: 'Select all', icon: 'checkbox', onClick: () => setSelected(new Set(visible.map((n) => n.id))) },
                { label: 'Make a copy', icon: 'copy', onClick: async () => { for (const id of ids) await store.duplicateNote(id); clear() } },
                { label: 'Ask Gemini', icon: 'sparkle', testId: 'bulk-gemini', onClick: () => { askGeminiAbout(ids); clear() } },
                ...(ids.length > 1 ? [{ label: 'Merge into one note', icon: 'merge', testId: 'bulk-merge', onClick: () => setDialog('merge') }] : []),
              ])}><Icon name="more" /></button>
            </>
          )}
        </div>
      )}

      <div className="chips" role="toolbar" aria-label="Filters">
        {FILTERS.map((f) => (
          <button key={f.id} type="button" className={`chip${filter === f.id ? ' selected' : ''}`} aria-pressed={filter === f.id} onClick={() => setFilter(f.id)}>
            {filter === f.id && f.id !== 'all' && <Icon name="check" size={16} />}{f.label}
          </button>
        ))}
        <button type="button" className={`chip${color ? ' selected' : ''}`} onClick={(e) => menu.open(e.currentTarget, [
          { label: 'Any color', onClick: () => setColor(null) },
          ...NOTE_COLORS.map((c) => ({ label: c.name, onClick: () => setColor(c.key) })),
        ])}>
          <Icon name="palette" size={16} />{color ? noteColor(color).name : 'Colors'}
        </button>
      </div>

      {mode === 'trash' && (
        <div className="row" style={{ justifyContent: 'space-between', margin: '4px 4px 12px' }}>
          <span className="muted small">Notes in Trash are deleted after 7 days.</span>
          {visible.length > 0 && <button type="button" className="btn danger" onClick={() => setDialog('empty')}>Empty Trash</button>}
        </div>
      )}

      {visible.length === 0 ? (
        <div className="empty" data-testid="empty-state">
          <img src={`${import.meta.env.BASE_URL}empty-notes.jpg`} alt="" />
          <h2>{query ? 'No matching notes' : mode === 'trash' ? 'Trash is empty' : mode === 'archive' ? 'No archived notes' : mode === 'reminders' ? 'No reminders yet' : mode === 'vault' ? 'The vault is empty' : 'Notes you add appear here'}</h2>
          <p>{query ? 'Try other words, or clear the filters.' : mode === 'notes' ? 'Take a note, a checklist, a sketch or a voice note.' : ''}</p>
        </div>
      ) : (
        <>
          {pinned.length > 0 && <div className="section-label">Pinned</div>}
          {pinned.length > 0 && <div className={`grid${s.settings.layout === 'list' ? ' list' : ''}`}>{pinned.map(card)}</div>}
          {pinned.length > 0 && others.length > 0 && <div className="section-label">Others</div>}
          <div className={`grid${s.settings.layout === 'list' ? ' list' : ''}`} data-testid="note-grid">{others.map(card)}</div>
        </>
      )}

      {dialog === 'color' && (
        <Dialog title="Note color" onClose={() => setDialog(null)}>
          <ColorPicker value={null} dark={dark} onPick={(k) => { store.setFlags(ids, { colorKey: k }); setDialog(null); clear() }} />
        </Dialog>
      )}
      {dialog === 'merge' && <MergeNotesDialog noteIds={ids} defaultTitle={visible.find((n) => ids.includes(n.id) && n.title.trim())?.title ?? 'Merged note'}
        onClose={() => setDialog(null)} onMerged={(id) => { clear(); openNote(id) }} />}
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
